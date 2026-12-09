package cc.fascinated.prism.identity.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class AuthEndpointTests extends IntegrationTestBase {

	private static final String PASSWORD = "correct-horse-battery";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private RedisConnectionFactory redisConnectionFactory;

	@BeforeEach
	void resetState() {
		jdbcTemplate.update("DELETE FROM users");
		jdbcTemplate.update("DELETE FROM spring_session");
		redisConnectionFactory.getConnection().serverCommands().flushAll();
	}

	private BrowserClient browser() {
		return new BrowserClient(port);
	}

	private String seedUser(String email) {
		jdbcTemplate.update("INSERT INTO users (email, email_verified_at, password_hash, display_name, role) "
			+ "VALUES (?, now(), ?, 'Seed', 'USER')",
			email, passwordEncoder.encode(PASSWORD));
		return email;
	}

	private static String login(String email, String password) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
	}

	private static String setupBody(String email) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\",\"displayName\":\"Admin\"}";
	}

	private static String uniqueEmail() {
		return "user-" + UUID.randomUUID() + "@example.com";
	}

	@Test
	void setupCreatesAdminOnceThenConflicts() throws Exception {
		BrowserClient client = browser();
		Reply status = client.get("/api/v1/setup/status");
		assertThat(status.status()).isEqualTo(200);
		assertThat(status.body().get("setupRequired").asBoolean()).isTrue();
		assertThat(client.cookie("XSRF-TOKEN")).isNotBlank();

		Reply created = client.post("/api/v1/setup", setupBody("Admin@Example.com"));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("role").asText()).isEqualTo("ADMIN");
		assertThat(jdbcTemplate.queryForObject("SELECT email_verified_at IS NOT NULL FROM users", Boolean.class)).isTrue();
		assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users", String.class))
			.startsWith("$argon2id$");

		assertThat(client.get("/api/v1/setup/status").body().get("setupRequired").asBoolean()).isFalse();
		Reply second = client.post("/api/v1/setup", setupBody(uniqueEmail()));
		assertThat(second.status()).isEqualTo(409);
		assertThat(second.body().get("code").asText()).isEqualTo("setup_completed");
	}

	@Test
	void concurrentSetupCreatesExactlyOneUser() throws Exception {
		int attempts = 8;
		CountDownLatch start = new CountDownLatch(1);
		List<CompletableFuture<Reply>> futures = new ArrayList<>();
		for (int i = 0; i < attempts; i++) {
			BrowserClient client = browser();
			client.get("/api/v1/setup/status");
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
	void setupValidatesInput() throws Exception {
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		Reply reply = client.post("/api/v1/setup", "{\"email\":\"nope\",\"password\":\"short\",\"displayName\":\"\"}");
		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("code").asText()).isEqualTo("validation_failed");
	}

	@Test
	void loginSucceedsCaseInsensitivelyAndSessionWorks() throws Exception {
		String email = seedUser("Mixed.Case@Example.com");
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");

		Reply reply = client.post("/api/v1/auth/login", login("mixed.CASE@example.COM", PASSWORD));
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("email").asText()).isEqualTo(email);
		assertThat(client.cookie("SESSION")).isNotBlank();

		Reply me = client.get("/api/v1/auth/me");
		assertThat(me.status()).isEqualTo(200);
		assertThat(me.body().get("role").asText()).isEqualTo("USER");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name IS NOT NULL",
			Integer.class)).isEqualTo(1);
	}

	@Test
	void unknownEmailAndWrongPasswordAreIndistinguishable() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");

		Reply wrongPassword = client.post("/api/v1/auth/login", login(email, "wrong-password-123"));
		Reply unknownEmail = client.post("/api/v1/auth/login", login(uniqueEmail(), "wrong-password-123"));

		assertThat(wrongPassword.status()).isEqualTo(401);
		assertThat(unknownEmail.status()).isEqualTo(401);
		assertThat(wrongPassword.body().get("code").asText()).isEqualTo("invalid_credentials");
		assertThat(unknownEmail.body()).isEqualTo(wrongPassword.body());
	}

	@Test
	void repeatedFailuresLockWithRetryAfter() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");

		for (int i = 0; i < 5; i++) {
			assertThat(client.post("/api/v1/auth/login", login(email, "wrong-password-123")).status()).isEqualTo(401);
		}
		Reply locked = client.post("/api/v1/auth/login", login(email, PASSWORD));
		assertThat(locked.status()).isEqualTo(429);
		assertThat(locked.body().get("code").asText()).isEqualTo("account_locked");
		assertThat(Long.parseLong(locked.retryAfter())).isBetween(1L, 900L);

		Reply unknownLocked = client.post("/api/v1/auth/login", login("ghost@example.com", "x"));
		assertThat(unknownLocked.status()).isEqualTo(401);
		for (int i = 0; i < 5; i++) {
			client.post("/api/v1/auth/login", login("ghost@example.com", "x"));
		}
		assertThat(client.post("/api/v1/auth/login", login("ghost@example.com", "x")).body().get("code").asText())
			.isEqualTo("account_locked");
	}

	@Test
	void lockoutIsTrackedPerClientIpHeader() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient first = browser().withHeader("CF-Connecting-IP", "203.0.113.10");
		BrowserClient second = browser().withHeader("CF-Connecting-IP", "203.0.113.11");
		first.get("/api/v1/setup/status");
		second.get("/api/v1/setup/status");

		for (int i = 0; i < 5; i++) {
			assertThat(first.post("/api/v1/auth/login", login(email, "wrong-password-123")).status()).isEqualTo(401);
		}
		assertThat(first.post("/api/v1/auth/login", login(email, PASSWORD)).status()).isEqualTo(429);
		assertThat(second.post("/api/v1/auth/login", login(email, PASSWORD)).status()).isEqualTo(200);
	}

	@Test
	void rotatingClientIpsStillLocksTheAccount() throws Exception {
		String email = seedUser(uniqueEmail());
		for (int i = 0; i < 20; i++) {
			BrowserClient client = browser().withHeader("CF-Connecting-IP", "198.51.100." + (i + 1));
			client.get("/api/v1/setup/status");
			assertThat(client.post("/api/v1/auth/login", login(email, "wrong-password-123")).status()).isEqualTo(401);
		}
		BrowserClient fresh = browser().withHeader("CF-Connecting-IP", "203.0.113.99");
		fresh.get("/api/v1/setup/status");
		Reply locked = fresh.post("/api/v1/auth/login", login(email, PASSWORD));
		assertThat(locked.status()).isEqualTo(429);
		assertThat(locked.body().get("code").asText()).isEqualTo("account_locked");
	}

	@Test
	void failedLoginAuditRowsAreCappedPerIp() throws Exception {
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		String countSql = "SELECT count(*) FROM audit_events WHERE action = 'user.login_failed'";
		int before = jdbcTemplate.queryForObject(countSql, Integer.class);
		for (int i = 0; i < 25; i++) {
			client.post("/api/v1/auth/login", login(uniqueEmail(), "wrong-password-123"));
		}
		assertThat(jdbcTemplate.queryForObject(countSql, Integer.class) - before).isEqualTo(20);
	}

	@Test
	void loginValidatesInput() throws Exception {
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		Reply reply = client.post("/api/v1/auth/login", "{\"email\":\"\",\"password\":\"\"}");
		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("code").asText()).isEqualTo("validation_failed");
	}

	@Test
	void logoutInvalidatesSession() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		client.post("/api/v1/auth/login", login(email, PASSWORD));
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);
		String sessionCookie = client.cookie("SESSION");

		assertThat(client.post("/api/v1/auth/logout", "{}").status()).isEqualTo(204);

		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(401);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
		assertThat(sessionCookie).isNotBlank();
	}

	@Test
	void stateChangingSessionEndpointRequiresCsrfToken() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		client.post("/api/v1/auth/login", login(email, PASSWORD));

		Reply withoutToken = client.post("/api/v1/auth/logout", "{}", false);
		assertThat(withoutToken.status()).isEqualTo(403);
		assertThat(withoutToken.body().get("code").asText()).isEqualTo("csrf_invalid");
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);
	}

	@Test
	void loginRequiresCsrfToken() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		assertThat(client.post("/api/v1/auth/login", login(email, PASSWORD), false).status()).isEqualTo(403);
	}

	@Test
	void meWithoutSessionIsUnauthenticated() throws Exception {
		Reply reply = browser().get("/api/v1/auth/me");
		assertThat(reply.status()).isEqualTo(401);
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.body().get("code").asText()).isEqualTo("unauthenticated");
	}

	@Test
	void disabledUserIsRejectedOnEveryEndpointAndLosesTheSession() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		assertThat(client.post("/api/v1/auth/login", login(email, PASSWORD)).status()).isEqualTo(200);
		assertThat(client.get("/api/v1/orgs").status()).isEqualTo(200);

		jdbcTemplate.update("UPDATE users SET disabled_at = now() WHERE email = ?", email);

		Reply orgs = client.get("/api/v1/orgs");
		assertThat(orgs.status()).isEqualTo(401);
		assertThat(orgs.body().get("code").asText()).isEqualTo("unauthenticated");
		assertThat(client.post("/api/v1/orgs", "{\"name\":\"Acme\",\"slug\":\"acme-disabled\"}").status())
			.isEqualTo(401);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session", Integer.class)).isZero();
	}

	@Test
	void loginRotatesTheCsrfToken() throws Exception {
		String email = seedUser(uniqueEmail());
		BrowserClient client = browser();
		client.get("/api/v1/setup/status");
		String tokenBeforeLogin = client.cookie("XSRF-TOKEN");
		assertThat(tokenBeforeLogin).isNotBlank();

		assertThat(client.post("/api/v1/auth/login", login(email, PASSWORD)).status()).isEqualTo(200);

		String tokenAfterLogin = client.cookie("XSRF-TOKEN");
		assertThat(tokenAfterLogin).isNotBlank().isNotEqualTo(tokenBeforeLogin);
		assertThat(client.post("/api/v1/auth/logout", null).status()).isEqualTo(204);
	}
}
