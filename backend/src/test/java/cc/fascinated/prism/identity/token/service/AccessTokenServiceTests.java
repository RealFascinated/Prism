package cc.fascinated.prism.identity.token.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.dto.CreatedAccessTokenResponse;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccessTokenServiceTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private AccessTokenService accessTokenService;

	private AccountFixtures accounts;
	private Account owner;
	private Account stranger;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		stranger = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		projectId = UUID.fromString(owner.client()
			.post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}").body().get("id").asString());
	}

	private CreatedAccessTokenResponse create(String name) {
		return accessTokenService.create(owner.id(), name, List.of(AccessTokenScope.DASHBOARDS_READ), null, null);
	}

	private static void assertCode(Runnable action, int status, String code) {
		assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class, (exception) -> {
			assertThat(exception.getStatus().value()).isEqualTo(status);
			assertThat(exception.getCode()).isEqualTo(code);
		});
	}

	@Test
	void createStoresOnlyTheHashAndAuthenticates() {
		CreatedAccessTokenResponse created = create("  Claude  ");

		assertThat(created.token()).startsWith("prm_").hasSizeGreaterThan(40);
		assertThat(created.accessToken().name()).isEqualTo("Claude");
		assertThat(created.token()).startsWith("prm_" + created.accessToken().tokenPrefix());
		assertThat(created.accessToken().tokenPrefix()).hasSize(8);
		String storedHash = jdbcTemplate.queryForObject("SELECT token_hash FROM access_tokens", String.class);
		assertThat(storedHash).isNotEqualTo(created.token()).hasSize(64);

		AccessTokenPrincipal principal = accessTokenService.authenticate(created.token());
		assertThat(principal.userId()).isEqualTo(owner.id());
		assertThat(principal.tokenId()).isEqualTo(created.accessToken().id());
		assertThat(principal.scopes()).containsExactly(AccessTokenScope.DASHBOARDS_READ);
		assertThat(principal.projectIds()).isNull();
	}

	@Test
	void rejectsDuplicateNamesPerUserButNotAcrossUsers() {
		create("one");

		assertCode(() -> create("one"), 409, "name_taken");
		assertThat(accessTokenService.create(stranger.id(), "one", List.of(AccessTokenScope.DASHBOARDS_READ), null, null))
			.isNotNull();
	}

	@Test
	void limitsTokensPerUser() {
		for (int index = 0; index < AccessTokenService.MAX_TOKENS_PER_USER; index++) {
			create("token-" + index);
		}

		assertCode(() -> create("one-too-many"), 409, "token_limit_reached");
	}

	@Test
	void validatesNameScopesAndExpiry() {
		List<AccessTokenScope> read = List.of(AccessTokenScope.DASHBOARDS_READ);

		assertCode(() -> accessTokenService.create(owner.id(), "   ", read, null, null), 400, "invalid_token");
		assertCode(() -> accessTokenService.create(owner.id(), "x".repeat(101), read, null, null), 400, "invalid_token");
		assertCode(() -> accessTokenService.create(owner.id(), "ok", List.of(), null, null), 400, "invalid_token");
		assertCode(() -> accessTokenService.create(owner.id(), "ok", read, null, 45), 400, "invalid_token");
	}

	@Test
	void expiryIsSetFromAllowedDays() {
		CreatedAccessTokenResponse created = accessTokenService.create(owner.id(), "expiring",
			List.of(AccessTokenScope.DASHBOARDS_READ), null, 30);

		Instant expiresAt = created.accessToken().expiresAt();
		assertThat(Duration.between(Instant.now(), expiresAt)).isBetween(Duration.ofDays(29), Duration.ofDays(31));
	}

	@Test
	void projectRestrictionMustListAccessibleProjects() {
		CreatedAccessTokenResponse created = accessTokenService.create(owner.id(), "scoped",
			List.of(AccessTokenScope.DASHBOARDS_READ), List.of(projectId, projectId), null);

		assertThat(created.accessToken().projectIds()).containsExactly(projectId);
		assertThat(accessTokenService.authenticate(created.token()).projectIds()).containsExactly(projectId);
		assertCode(() -> accessTokenService.create(stranger.id(), "nope", List.of(AccessTokenScope.DASHBOARDS_READ),
			List.of(projectId), null), 404, "project_not_found");
		assertCode(() -> accessTokenService.create(owner.id(), "missing", List.of(AccessTokenScope.DASHBOARDS_READ),
			List.of(UUID.randomUUID()), null), 404, "project_not_found");
	}

	@Test
	void authenticateRejectsUnknownMalformedAndExpiredTokens() {
		CreatedAccessTokenResponse created = create("soon-expired");
		jdbcTemplate.update("UPDATE access_tokens SET expires_at = now() - interval '1 minute'");

		assertCode(() -> accessTokenService.authenticate(created.token()), 401, "invalid_token");
		assertCode(() -> accessTokenService.authenticate("prm_unknown"), 401, "invalid_token");
		assertCode(() -> accessTokenService.authenticate("not-a-token"), 401, "invalid_token");
		assertCode(() -> accessTokenService.authenticate(null), 401, "invalid_token");
	}

	@Test
	void authenticateRejectsDisabledAndUnverifiedUsers() {
		CreatedAccessTokenResponse created = create("owner-token");

		jdbcTemplate.update("UPDATE users SET disabled_at = now() WHERE id = ?", owner.id());
		assertCode(() -> accessTokenService.authenticate(created.token()), 401, "invalid_token");

		jdbcTemplate.update("UPDATE users SET disabled_at = NULL, email_verified_at = NULL WHERE id = ?", owner.id());
		assertCode(() -> accessTokenService.authenticate(created.token()), 401, "invalid_token");
	}

	@Test
	void lastUsedIsStampedOnlyWhenStale() {
		CreatedAccessTokenResponse created = create("tracked");
		UUID tokenId = created.accessToken().id();

		accessTokenService.authenticate(created.token());
		Instant first = lastUsed(tokenId);
		assertThat(first).isNotNull();

		accessTokenService.authenticate(created.token());
		assertThat(lastUsed(tokenId)).isEqualTo(first);

		jdbcTemplate.update("UPDATE access_tokens SET last_used_at = now() - interval '1 hour' WHERE id = ?", tokenId);
		Instant stale = lastUsed(tokenId);
		accessTokenService.authenticate(created.token());
		assertThat(lastUsed(tokenId)).isAfter(stale);
	}

	private Instant lastUsed(UUID tokenId) {
		return jdbcTemplate.queryForObject("SELECT last_used_at FROM access_tokens WHERE id = ?", Instant.class, tokenId);
	}

	@Test
	void revokeDeletesTheTokenAndOnlyTheOwnerMayRevoke() {
		CreatedAccessTokenResponse created = create("to-revoke");
		UUID tokenId = created.accessToken().id();

		assertCode(() -> accessTokenService.revoke(stranger.id(), tokenId), 404, "token_not_found");
		assertThat(accessTokenService.list(owner.id())).hasSize(1);

		accessTokenService.revoke(owner.id(), tokenId);
		assertThat(accessTokenService.list(owner.id())).isEmpty();
		assertCode(() -> accessTokenService.authenticate(created.token()), 401, "invalid_token");
		assertCode(() -> accessTokenService.revoke(owner.id(), tokenId), 404, "token_not_found");
		assertThat(jdbcTemplate.queryForObject(
			"SELECT count(*) FROM audit_events WHERE action IN ('access_token.created', 'access_token.revoked') "
				+ "AND target_id = ? AND detail::text NOT LIKE '%prm_%'", Integer.class, tokenId.toString())).isEqualTo(2);
	}

	@Test
	void scopeAndProjectChecks() {
		UUID other = UUID.randomUUID();
		AccessTokenPrincipal readOnly = new AccessTokenPrincipal(UUID.randomUUID(), owner.id(), "t",
			java.util.Set.of(AccessTokenScope.DASHBOARDS_READ), java.util.Set.of(projectId));
		AccessTokenPrincipal writer = new AccessTokenPrincipal(UUID.randomUUID(), owner.id(), "t",
			java.util.Set.of(AccessTokenScope.DASHBOARDS_WRITE), null);

		AccessTokenService.requireScope(readOnly, AccessTokenScope.DASHBOARDS_READ);
		AccessTokenService.requireScope(writer, AccessTokenScope.DASHBOARDS_READ);
		AccessTokenService.requireScope(writer, AccessTokenScope.DASHBOARDS_WRITE);
		assertCode(() -> AccessTokenService.requireScope(readOnly, AccessTokenScope.DASHBOARDS_WRITE), 403,
			"insufficient_scope");
		AccessTokenService.requireProjectAllowed(readOnly, projectId);
		AccessTokenService.requireProjectAllowed(writer, other);
		assertCode(() -> AccessTokenService.requireProjectAllowed(readOnly, other), 403, "project_not_allowed");
	}
}
