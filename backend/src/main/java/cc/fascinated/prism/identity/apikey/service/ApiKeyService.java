package cc.fascinated.prism.identity.apikey.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.identity.apikey.dto.ApiKeyResponse;
import cc.fascinated.prism.identity.apikey.dto.CreatedApiKeyResponse;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.identity.apikey.model.ApiKeyRow;
import cc.fascinated.prism.identity.apikey.repository.ApiKeyRepository;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creating, listing and revoking a project's API keys. Only the SHA-256 of a key is stored, so the full key exists
 * only in the create response.
 */
@Service
public class ApiKeyService {

	private final ApiKeyRepository apiKeyRepository;
	private final AccessService accessService;
	private final AuditService auditService;
	private final Clock clock;

	public ApiKeyService(ApiKeyRepository apiKeyRepository, AccessService accessService, AuditService auditService,
		Clock clock) {
		this.apiKeyRepository = apiKeyRepository;
		this.accessService = accessService;
		this.auditService = auditService;
		this.clock = clock;
	}

	/**
	 * Creates an API key.
	 *
	 * @param userId the acting user
	 * @param projectId the project the key ingests into
	 * @param name a label for the key
	 * @param kind the key kind
	 * @param allowedOrigins the origins a PUBLIC key may be used from; {@code null} or empty for a SECRET key
	 * @return the key's details and the full key
	 * @throws ApiException 400 {@code invalid_origins} when origins are missing for a PUBLIC key or given for a
	 * SECRET key, 409 {@code project_archived}
	 */
	@Transactional
	public CreatedApiKeyResponse createKey(UUID userId, UUID projectId, String name, ApiKeyKind kind,
		List<String> allowedOrigins) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.MANAGE_API_KEYS);
		List<String> origins = allowedOrigins == null ? List.of() : allowedOrigins.stream().distinct().toList();
		if (kind == ApiKeyKind.PUBLIC && origins.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_origins",
				"A public key needs at least one allowed origin");
		}
		if (kind == ApiKeyKind.SECRET && !origins.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_origins",
				"A secret key cannot have allowed origins");
		}
		String key = ApiKeyGenerator.generate(kind);
		ApiKeyRow row = new ApiKeyRow(access.project(), name.strip(), kind, ApiKeyGenerator.displayPrefix(kind, key),
			HashUtils.sha256(key), origins, userId, clock.instant());
		apiKeyRepository.saveAndFlush(row);
		recordKey(AuditAction.API_KEY_CREATED, userId, access.project(), row);
		return new CreatedApiKeyResponse(key, toResponse(row));
	}

	/**
	 * Lists a project's keys, newest first, including revoked ones. The key itself is never returned.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @return the project's keys
	 */
	@Transactional(readOnly = true)
	public List<ApiKeyResponse> listKeys(UUID userId, UUID projectId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.MANAGE_API_KEYS);
		return apiKeyRepository.findAllOfProject(projectId).stream().map(ApiKeyService::toResponse).toList();
	}

	/**
	 * Revokes a key so ingest rejects it from now on. Revoking a revoked key changes nothing.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param keyId the key to revoke
	 * @throws ApiException 404 {@code api_key_not_found}, 409 {@code project_archived}
	 */
	@Transactional
	public void revokeKey(UUID userId, UUID projectId, UUID keyId) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.MANAGE_API_KEYS);
		ApiKeyRow key = apiKeyRepository.findOfProject(keyId, projectId).orElseThrow(
			() -> new ApiException(HttpStatus.NOT_FOUND, "api_key_not_found", "API key not found"));
		if (!key.isRevoked()) {
			key.revoke(clock.instant());
			recordKey(AuditAction.API_KEY_REVOKED, userId, access.project(), key);
		}
	}

	private void recordKey(AuditAction action, UUID userId, ProjectRow project, ApiKeyRow key) {
		auditService.record(AuditEvent.of(action).actor(userId).org(project.getOrgId()).project(project.getId())
			.target(AuditTargetType.API_KEY, key.getId()).detail(AuditDetailKey.NAME, key.getName())
			.detail(AuditDetailKey.KIND, key.getKind()).detail(AuditDetailKey.KEY_PREFIX, key.getKeyPrefix()));
	}

	private static ApiKeyResponse toResponse(ApiKeyRow key) {
		return new ApiKeyResponse(key.getId(), key.getName(), key.getKind(), key.getKeyPrefix(),
			List.copyOf(key.getAllowedOrigins()), key.getCreatedAt(), key.getLastUsedAt(), key.getRevokedAt());
	}
}
