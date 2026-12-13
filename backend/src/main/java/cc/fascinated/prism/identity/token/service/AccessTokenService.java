package cc.fascinated.prism.identity.token.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.persistence.ConstraintViolations;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.common.security.SecureTokens;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.identity.auth.config.AuthProperties;
import cc.fascinated.prism.identity.token.dto.AccessTokenResponse;
import cc.fascinated.prism.identity.token.dto.CreatedAccessTokenResponse;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenRow;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.identity.token.repository.AccessTokenRepository;
import cc.fascinated.prism.identity.user.UserService;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating, listing, revoking and authenticating personal access tokens. A token acts as its owner and can only
 * narrow what the owner may do. Only the SHA-256 of a token is stored, so the full token exists only in the create
 * response.
 */
@Service
public class AccessTokenService {

	public static final String TOKEN_PREFIX = "prm_";
	public static final int MAX_TOKENS_PER_USER = 20;
	private static final Set<Integer> ALLOWED_EXPIRY_DAYS = Set.of(30, 90, 365);
	private static final int DISPLAY_CHARACTERS = 8;
	private static final String NAME_UNIQUE_CONSTRAINT = "access_tokens_user_id_name_key";
	private static final String NAME_TAKEN_CODE = "name_taken";
	private static final String NAME_TAKEN_DETAIL = "You already have a token with this name";

	private final AccessTokenRepository accessTokenRepository;
	private final AccessService accessService;
	private final UserService userService;
	private final AuditService auditService;
	private final AuthProperties authProperties;
	private final Clock clock;

	public AccessTokenService(AccessTokenRepository accessTokenRepository, AccessService accessService,
		UserService userService, AuditService auditService, AuthProperties authProperties, Clock clock) {
		this.accessTokenRepository = accessTokenRepository;
		this.accessService = accessService;
		this.userService = userService;
		this.auditService = auditService;
		this.authProperties = authProperties;
		this.clock = clock;
	}

	/**
	 * Creates a token for a user.
	 *
	 * @param userId the owner
	 * @param name a label, 1 to 100 characters, unique among the user's tokens
	 * @param scopes what the token may do; not empty
	 * @param projectIds the projects the token is limited to, or {@code null} for all the user's projects
	 * @param expiresInDays 30, 90 or 365, or {@code null} for a token that never expires
	 * @return the token's details and the full token
	 * @throws ApiException 400 {@code invalid_token} for a bad name, scope list or expiry, 404
	 * {@code project_not_found} for a project the user cannot access, 409 {@code name_taken} or
	 * {@code token_limit_reached}
	 */
	@Transactional
	public CreatedAccessTokenResponse create(UUID userId, String name, List<AccessTokenScope> scopes,
		List<UUID> projectIds, Integer expiresInDays) {
		String label = name == null ? "" : name.strip();
		if (label.isEmpty() || label.length() > 100) {
			throw invalid("The name must be 1 to 100 characters");
		}
		if (scopes == null || scopes.isEmpty()) {
			throw invalid("Pick at least one scope");
		}
		if (expiresInDays != null && !ALLOWED_EXPIRY_DAYS.contains(expiresInDays)) {
			throw invalid("Expiry must be 30, 90 or 365 days");
		}
		List<UUID> projects = projectIds == null ? null : projectIds.stream().distinct().toList();
		if (projects != null) {
			for (UUID projectId : projects) {
				accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
			}
		}
		if (accessTokenRepository.countByUserId(userId) >= MAX_TOKENS_PER_USER) {
			throw new ApiException(HttpStatus.CONFLICT, "token_limit_reached",
				"You can have at most " + MAX_TOKENS_PER_USER + " tokens. Revoke one first");
		}
		if (accessTokenRepository.existsByUserIdAndName(userId, label)) {
			throw nameTaken();
		}
		String token = TOKEN_PREFIX + SecureTokens.generate();
		Instant now = clock.instant();
		AccessTokenRow row = new AccessTokenRow(userId, label,
			token.substring(TOKEN_PREFIX.length(), TOKEN_PREFIX.length() + DISPLAY_CHARACTERS),
			HashUtils.sha256Hex(token), scopes.stream().distinct().map(AccessTokenScope::value).toList(), projects,
			expiresInDays == null ? null : now.plus(Duration.ofDays(expiresInDays)), now);
		try {
			accessTokenRepository.saveAndFlush(row);
		} catch (DataIntegrityViolationException exception) {
			throw ConstraintViolations.conflictOrSelf(exception, NAME_UNIQUE_CONSTRAINT, NAME_TAKEN_CODE,
				NAME_TAKEN_DETAIL);
		}
		record(AuditAction.ACCESS_TOKEN_CREATED, userId, row);
		return new CreatedAccessTokenResponse(token, toResponse(row));
	}

	/**
	 * Lists a user's tokens, newest first. The token itself is never returned.
	 *
	 * @param userId the owner
	 * @return the user's tokens
	 */
	@Transactional(readOnly = true)
	public List<AccessTokenResponse> list(UUID userId) {
		return accessTokenRepository.findAllOfUser(userId).stream().map(AccessTokenService::toResponse).toList();
	}

	/**
	 * Revokes a token by deleting it, so it stops working at once.
	 *
	 * @param userId the owner
	 * @param tokenId the token to revoke
	 * @throws ApiException 404 {@code token_not_found}, also for another user's token
	 */
	@Transactional
	public void revoke(UUID userId, UUID tokenId) {
		AccessTokenRow row = accessTokenRepository.findOfUser(tokenId, userId).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "token_not_found", "Token not found"));
		accessTokenRepository.delete(row);
		record(AuditAction.ACCESS_TOKEN_REVOKED, userId, row);
	}

	/**
	 * Resolves a raw token to its principal on every call (no cache, so a revoked token or disabled user takes effect
	 * at once) and records its use at most once per session touch interval.
	 *
	 * @return who the token acts as and what it may do
	 * @throws ApiException 401 {@code invalid_token} for an unknown or expired token, or an owner who can no longer
	 * sign in
	 */
	@Transactional
	public AccessTokenPrincipal authenticate(String rawToken) {
		if (rawToken == null || !rawToken.startsWith(TOKEN_PREFIX)) {
			throw invalidToken();
		}
		AccessTokenRow row = accessTokenRepository.findByTokenHash(HashUtils.sha256Hex(rawToken)).orElseThrow(
			AccessTokenService::invalidToken);
		Instant now = clock.instant();
		if (row.isExpired(now)) {
			throw invalidToken();
		}
		userService.findActiveById(row.getUserId()).filter((user) -> user.isEmailVerified()).orElseThrow(
			AccessTokenService::invalidToken);
		Instant staleBefore = now.minus(authProperties.sessionTouchInterval());
		if (row.getLastUsedAt() == null || row.getLastUsedAt().isBefore(staleBefore)) {
			accessTokenRepository.touchLastUsed(row.getId(), now, staleBefore);
		}
		Set<AccessTokenScope> scopes = EnumSet.noneOf(AccessTokenScope.class);
		row.getScopes().forEach((value) -> AccessTokenScope.fromValue(value).ifPresent(scopes::add));
		return new AccessTokenPrincipal(row.getId(), row.getUserId(), row.getName(), Set.copyOf(scopes),
			row.getProjectIds() == null ? null : new LinkedHashSet<>(row.getProjectIds()));
	}

	/**
	 * Checks that the token holds a scope, directly or through write implying read.
	 *
	 * @param principal the authenticated token
	 * @param scope the scope the action needs
	 * @throws ApiException 403 {@code insufficient_scope}
	 */
	public static void requireScope(AccessTokenPrincipal principal, AccessTokenScope scope) {
		if (principal.scopes().stream().noneMatch((granted) -> granted.permits(scope))) {
			throw new ApiException(HttpStatus.FORBIDDEN, "insufficient_scope",
				"The token needs the " + scope.value() + " scope");
		}
	}

	/**
	 * Checks that the token may be used on a project.
	 *
	 * @param principal the authenticated token
	 * @param projectId the project being accessed
	 * @throws ApiException 403 {@code project_not_allowed} when the token is limited to other projects
	 */
	public static void requireProjectAllowed(AccessTokenPrincipal principal, UUID projectId) {
		if (!principal.allowsProject(projectId)) {
			throw new ApiException(HttpStatus.FORBIDDEN, "project_not_allowed",
				"The token cannot access project " + projectId);
		}
	}

	private void record(AuditAction action, UUID userId, AccessTokenRow row) {
		auditService.record(AuditEvent.of(action).actor(userId).target(AuditTargetType.ACCESS_TOKEN, row.getId())
			.detail(AuditDetailKey.NAME, row.getName()));
	}

	private static ApiException invalid(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_token", detail);
	}

	private static ApiException nameTaken() {
		return new ApiException(HttpStatus.CONFLICT, NAME_TAKEN_CODE, NAME_TAKEN_DETAIL);
	}

	private static ApiException invalidToken() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "The access token is not valid");
	}

	private static AccessTokenResponse toResponse(AccessTokenRow row) {
		return new AccessTokenResponse(row.getId(), row.getName(), row.getTokenPrefix(),
			row.getScopes().stream().map((value) -> AccessTokenScope.fromValue(value).orElseThrow()).toList(),
			row.getProjectIds() == null ? null : List.copyOf(row.getProjectIds()), row.getExpiresAt(),
			row.getLastUsedAt(), row.getCreatedAt());
	}
}
