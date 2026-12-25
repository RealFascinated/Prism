package cc.fascinated.prism.identity.auth.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;

class AuthEndpointTests extends IntegrationTestBase {

	private static final String PASSWORD = "correct-horse-battery";

	@Autowired
	private RedisConnectionFactory redisConnectionFactory;

	@BeforeEach
	void resetState() {
		jdbcTemplate.update("DELETE FROM users");
		jdbcTemplate.update("DELETE FROM spring_session");
		redisConnectionFactory.getConnection().serverCommands().flushAll();
	}

	private static String setupBody(String email) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"Admin\"}";
	}

	private static String uniqueEmail() {
		return "user-" + UUID.randomUUID() + "@example.com";
	}

	@Test
	void setupCreatesAdminOnceThenConflicts() throws Exception {
		BrowserClient client = anonymous();
		Reply status = client.get("/api/v1/setup/status");
		assertThat(status.body().get("setupRequired").asBoolean()).isTrue();

		Reply created = client.post("/api/v1/setup", setupBody("Admin@Example.com"));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("role").asString()).isEqualTo("ADMIN");
		assertThat(jdbcTemplate.queryForObject("SELECT email_verified_at IS NOT NULL FROM users", Boolean.class)).isTrue();
		assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users", String.class))
			.startsWith("$argon2id$");

		assertThat(client.get("/api/v1/setup/status").body().get("setupRequired").asBoolean()).isFalse();
		Reply second = client.post("/api/v1/setup", setupBody(uniqueEmail()));
		assertThat(second.status()).isEqualTo(409);
		assertThat(second.body().get("code").asString()).isEqualTo("setup_completed");
	}

	@Test
	void concurrentSetupCreatesExactlyOneUser() throws Exception {
		int attempts = 8;
		CountDownLatch start = new CountDownLatch(1);
		List<CompletableFuture<Reply>> futures = new ArrayList<>();
		for (int i = 0; i < attempts; i++) {
			BrowserClient client = anonymous();
			String email = uniqueEmail();
			futures.add(CompletableFuture.supplyAsync(() -> {
				try {
					start.await();
					return client.post("/api/v1/setup", setupBody(email));
				} catch (Exception exception) {
					throw new IllegalStateException(exception);
				}
			}));
		}
		start.countDown();
		List<Integer> statuses = futures.stream().map((future) -> future.join().status()).toList();

		assertThat(statuses.stream().filter((value) -> value == 201)).hasSize(1);
		assertThat(statuses.stream().filter((value) -> value == 409)).hasSize(attempts - 1);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(1);
	}

	@Test
	void loginSucceedsCaseInsensitivelyAndSessionWorks() throws Exception {
		String email = accounts().seedUser("Mixed.Case@Example.com", true);
		BrowserClient client = anonymous();

		Reply reply = client.post("/api/v1/auth/login", AccountFixtures.loginBody("mixed.CASE@example.COM", PASSWORD));
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("email").asString()).isEqualTo(email);
		assertThat(client.cookie("SESSION")).isNotBlank();

		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);
	}

	@Test
	void unknownEmailAndWrongPasswordAreIndistinguishable() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();

		Reply wrongPassword = client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, "wrong-password-123"));
		Reply unknownEmail = client.post("/api/v1/auth/login", AccountFixtures.loginBody(uniqueEmail(), "wrong-password-123"));

		assertThat(wrongPassword.status()).isEqualTo(401);
		assertThat(unknownEmail.status()).isEqualTo(401);
		assertThat(wrongPassword.body().get("code").asString()).isEqualTo("invalid_credentials");
		assertThat(unknownEmail.body()).isEqualTo(wrongPassword.body());
	}

	@Test
	void repeatedFailuresLockWithRetryAfter() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();

		for (int i = 0; i < 5; i++) {
			assertThat(client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, "wrong-password-123")).status()).isEqualTo(401);
		}
		Reply locked = client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD));
		assertThat(locked.status()).isEqualTo(429);
		assertThat(locked.body().get("code").asString()).isEqualTo("account_locked");
		assertThat(Long.parseLong(locked.retryAfter())).isBetween(1L, 900L);

		Reply unknownLocked = client.post("/api/v1/auth/login", AccountFixtures.loginBody("ghost@example.com", "x"));
		assertThat(unknownLocked.status()).isEqualTo(401);
		for (int i = 0; i < 5; i++) {
			client.post("/api/v1/auth/login", AccountFixtures.loginBody("ghost@example.com", "x"));
		}
		assertThat(client.post("/api/v1/auth/login", AccountFixtures.loginBody("ghost@example.com", "x")).body().get("code").asString())
			.isEqualTo("account_locked");
	}

	@Test
	void lockoutIsTrackedPerClientIpHeader() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient first = anonymous().withHeader("CF-Connecting-IP", "203.0.113.10");
		BrowserClient second = anonymous().withHeader("CF-Connecting-IP", "203.0.113.11");

		for (int i = 0; i < 5; i++) {
			assertThat(first.post("/api/v1/auth/login", AccountFixtures.loginBody(email, "wrong-password-123")).status()).isEqualTo(401);
		}
		assertThat(first.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD)).status()).isEqualTo(429);
		assertThat(second.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD)).status()).isEqualTo(200);
	}

	@Test
	void failedLoginAuditRowsAreCappedPerIp() throws Exception {
		BrowserClient client = anonymous();
		String countSql = "SELECT count(*) FROM audit_events WHERE action = 'user.login_failed'";
		int before = jdbcTemplate.queryForObject(countSql, Integer.class);
		for (int i = 0; i < 25; i++) {
			client.post("/api/v1/auth/login", AccountFixtures.loginBody(uniqueEmail(), "wrong-password-123"));
		}
		assertThat(jdbcTemplate.queryForObject(countSql, Integer.class) - before).isEqualTo(20);
	}

	@Test
	void logoutInvalidatesSession() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();
		client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD));
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);

		assertThat(client.post("/api/v1/auth/logout", "{}").status()).isEqualTo(204);

		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(401);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
	}

	@Test
	void sessionCookieLastsThirtyDaysAndSlidesWithUse() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();
		assertThat(client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD)).status()).isEqualTo(200);
		assertThat(client.lastSetCookie("SESSION")).contains("Max-Age=2592000");

		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);
		assertThat(client.lastSetCookie("SESSION")).contains("Max-Age=2592000");

		assertThat(client.post("/api/v1/auth/logout", "{}").status()).isEqualTo(204);
		assertThat(client.lastSetCookie("SESSION")).contains("Max-Age=0");
		assertThat(client.cookie("SESSION")).isNull();
	}

	@Test
	void stateChangingSessionEndpointRequiresCsrfToken() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();
		client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD));

		Reply withoutToken = client.post("/api/v1/auth/logout", "{}", false);
		assertThat(withoutToken.status()).isEqualTo(403);
		assertThat(withoutToken.body().get("code").asString()).isEqualTo("csrf_invalid");
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);
	}

	@Test
	void meWithoutSessionIsUnauthenticated() throws Exception {
		assertProblem(anonymous().get("/api/v1/auth/me"), 401, "unauthenticated");
	}

	@Test
	void disabledUserIsRejectedOnEveryEndpoint() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();
		assertThat(client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD)).status()).isEqualTo(200);
		assertThat(client.get("/api/v1/orgs").status()).isEqualTo(200);

		jdbcTemplate.update("UPDATE users SET disabled_at = now() WHERE email = ?", email);

		Reply orgs = client.get("/api/v1/orgs");
		assertThat(orgs.status()).isEqualTo(401);
		assertThat(orgs.body().get("code").asString()).isEqualTo("unauthenticated");
	}

	@Test
	void loginRotatesTheCsrfToken() throws Exception {
		String email = accounts().seedUser(uniqueEmail(), true);
		BrowserClient client = anonymous();
		String tokenBeforeLogin = client.cookie("XSRF-TOKEN");
		assertThat(tokenBeforeLogin).isNotBlank();

		assertThat(client.post("/api/v1/auth/login", AccountFixtures.loginBody(email, PASSWORD)).status()).isEqualTo(200);

		String tokenAfterLogin = client.cookie("XSRF-TOKEN");
		assertThat(tokenAfterLogin).isNotBlank().isNotEqualTo(tokenBeforeLogin);
	}
}
