package cc.fascinated.prism.identity.auth.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MailpitClient.Mail;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class AccountEmailEndpointTests extends IntegrationTestBase {

	private static final String PASSWORD = "correct-horse-battery";
	private static final String NEW_PASSWORD = "a-brand-new-passphrase";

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

	private BrowserClient browser() throws Exception {
		BrowserClient client = new BrowserClient(port);
		client.get("/api/v1/setup/status");
		return client;
	}

	private String seedUser(boolean verified) {
		String email = "user-" + UUID.randomUUID() + "@example.com";
		jdbcTemplate.update("INSERT INTO users (email, email_verified_at, password_hash, display_name, role) "
			+ "VALUES (?, " + (verified ? "now()" : "NULL") + ", ?, 'Seed', 'USER')", email,
			passwordEncoder.encode(PASSWORD));
		return email;
	}

	private static String json(String... pairs) {
		StringBuilder body = new StringBuilder("{");
		for (int i = 0; i < pairs.length; i += 2) {
			body.append(i > 0 ? "," : "").append('"').append(pairs[i]).append("\":\"").append(pairs[i + 1]).append('"');
		}
		return body.append('}').toString();
	}

	private Reply login(BrowserClient client, String email, String password) throws Exception {
		return client.post("/api/v1/auth/login", json("email", email, "password", password));
	}

	private String requestToken(String path, String email, int mailCount) throws Exception {
		Reply reply = browser().post(path, json("email", email));
		assertThat(reply.status()).isEqualTo(202);
		List<Mail> mails = mailpit().awaitMails(email, mailCount);
		return mails.getLast().token();
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	@Test
	void unverifiedUserCannotLogInUntilTheEmailIsVerified() throws Exception {
		String email = seedUser(false);

		assertProblem(login(browser(), email, PASSWORD), 403, "email_not_verified");
		assertProblem(login(browser(), email, "wrong-password-here"), 401, "invalid_credentials");

		String token = requestToken("/api/v1/auth/resend-verification", email, 1);
		Reply verified = browser().post("/api/v1/auth/verify-email", json("token", token));
		assertThat(verified.status()).isEqualTo(204);
		assertThat(jdbcTemplate.queryForObject("SELECT email_verified_at IS NOT NULL FROM users WHERE email = ?",
			Boolean.class, email)).isTrue();
		assertThat(login(browser(), email, PASSWORD).status()).isEqualTo(200);
	}

	@Test
	void verificationMailLinksToThePublicBaseUrlAndIsMultipart() throws Exception {
		String email = seedUser(false);
		String token = requestToken("/api/v1/auth/resend-verification", email, 1);

		Mail mail = mailpit().mailsTo(email).getFirst();
		String link = "http://localhost:3000/verify-email?token=" + token;
		assertThat(mail.from()).isEqualTo("prism@localhost");
		assertThat(mail.subject()).isEqualTo("Verify your email for Prism");
		assertThat(mail.text()).contains(link).contains("Hi Seed").contains("24 hours");
		assertThat(mail.html()).contains("href=\"" + link + "\"");
	}

	@Test
	void onlyTheTokenHashIsStored() throws Exception {
		String email = seedUser(false);
		String token = requestToken("/api/v1/auth/resend-verification", email, 1);

		List<byte[]> hashes = jdbcTemplate.query("SELECT token_hash FROM user_tokens",
			(row, index) -> row.getBytes(1));
		assertThat(hashes).hasSize(1);
		assertThat(hashes.getFirst()).isEqualTo(HashUtils.sha256(token));
	}

	@Test
	void aTokenWorksOnce() throws Exception {
		String email = seedUser(false);
		String token = requestToken("/api/v1/auth/resend-verification", email, 1);

		assertThat(browser().post("/api/v1/auth/verify-email", json("token", token)).status()).isEqualTo(204);
		assertProblem(browser().post("/api/v1/auth/verify-email", json("token", token)), 400, "invalid_token");
	}

	@Test
	void anExpiredTokenIsRejectedWithItsOwnCode() throws Exception {
		String email = seedUser(false);
		String token = requestToken("/api/v1/auth/resend-verification", email, 1);
		jdbcTemplate.update("UPDATE user_tokens SET expires_at = now() - interval '1 minute'");

		assertProblem(browser().post("/api/v1/auth/verify-email", json("token", token)), 410, "token_expired");
		assertThat(jdbcTemplate.queryForObject("SELECT email_verified_at IS NULL FROM users WHERE email = ?",
			Boolean.class, email)).isTrue();
	}

	@Test
	void tokensHaveTheDocumentedLifetimes() throws Exception {
		String unverified = seedUser(false);
		requestToken("/api/v1/auth/resend-verification", unverified, 1);
		String forgotten = seedUser(true);
		requestToken("/api/v1/auth/forgot-password", forgotten, 1);

		assertThat(lifetimeMinutes("EMAIL_VERIFICATION")).isBetween(24L * 60 - 1, 24L * 60 + 1);
		assertThat(lifetimeMinutes("PASSWORD_RESET")).isBetween(59L, 61L);
	}

	private long lifetimeMinutes(String kind) {
		return jdbcTemplate.queryForObject(
			"SELECT round(extract(epoch FROM expires_at - created_at) / 60) FROM user_tokens WHERE kind = ?",
			Long.class, kind);
	}

	@Test
	void issuingANewTokenInvalidatesTheOlderOne() throws Exception {
		String email = seedUser(false);
		String first = requestToken("/api/v1/auth/resend-verification", email, 1);
		String second = requestToken("/api/v1/auth/resend-verification", email, 2);

		assertThat(second).isNotEqualTo(first);
		assertProblem(browser().post("/api/v1/auth/verify-email", json("token", first)), 400, "invalid_token");
		assertThat(browser().post("/api/v1/auth/verify-email", json("token", second)).status()).isEqualTo(204);
	}

	@Test
	void aTokenOfAnotherKindIsRejected() throws Exception {
		String email = seedUser(true);
		String resetToken = requestToken("/api/v1/auth/forgot-password", email, 1);

		assertProblem(browser().post("/api/v1/auth/verify-email", json("token", resetToken)), 400, "invalid_token");
		assertProblem(browser().post("/api/v1/auth/verify-email", json("token", "not-a-real-token")), 400,
			"invalid_token");
	}

	@Test
	void requestsLookTheSameForUnknownAndKnownAddresses() throws Exception {
		String known = seedUser(true);
		String unknown = "nobody-" + UUID.randomUUID() + "@example.com";

		for (String path : List.of("/api/v1/auth/forgot-password", "/api/v1/auth/resend-verification")) {
			Reply forKnown = browser().post(path, json("email", known));
			Reply forUnknown = browser().post(path, json("email", unknown));
			assertThat(forKnown.status()).isEqualTo(202);
			assertThat(forUnknown.status()).isEqualTo(202);
			assertThat(forUnknown.body()).isEqualTo(forKnown.body());
		}
		assertThat(mailpit().awaitMails(known, 1)).hasSize(1);
		assertThat(mailpit().staysEmpty(unknown, Duration.ofSeconds(2))).isTrue();
	}

	@Test
	void verificationIsNotResentToAVerifiedAddress() throws Exception {
		String email = seedUser(true);

		assertThat(browser().post("/api/v1/auth/resend-verification", json("email", email)).status()).isEqualTo(202);
		assertThat(mailpit().staysEmpty(email, Duration.ofSeconds(2))).isTrue();
	}

	@Test
	void resetChangesThePasswordEndsEverySessionAndLiftsTheLockout() throws Exception {
		String email = seedUser(true);
		BrowserClient firstDevice = browser();
		BrowserClient secondDevice = browser();
		assertThat(login(firstDevice, email, PASSWORD).status()).isEqualTo(200);
		assertThat(login(secondDevice, email, PASSWORD).status()).isEqualTo(200);
		for (int attempt = 0; attempt < 5; attempt++) {
			login(browser(), email, "wrong-password-here");
		}
		assertProblem(login(browser(), email, PASSWORD), 429, "account_locked");

		String token = requestToken("/api/v1/auth/forgot-password", email, 1);
		Reply reset = browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", NEW_PASSWORD));
		assertThat(reset.status()).isEqualTo(204);

		assertThat(firstDevice.get("/api/v1/auth/me").status()).isEqualTo(401);
		assertThat(secondDevice.get("/api/v1/auth/me").status()).isEqualTo(401);
		assertProblem(login(browser(), email, PASSWORD), 401, "invalid_credentials");
		assertThat(login(browser(), email, NEW_PASSWORD).status()).isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email))
			.startsWith("$argon2id$");

		List<Mail> mails = mailpit().awaitMails(email, 2);
		assertThat(mails.getFirst().subject()).isEqualTo("Reset your Prism password");
		assertThat(mails.getFirst().text()).contains("http://localhost:3000/reset-password?token=" + token)
			.contains("1 hour");
		assertThat(mails.get(1).subject()).isEqualTo("Your Prism password was changed");
		assertThat(mails.get(1).text()).contains("http://localhost:3000/forgot-password");
	}

	@Test
	void resetTokenWorksOnceAndWeakPasswordsKeepItUsable() throws Exception {
		String email = seedUser(true);
		String token = requestToken("/api/v1/auth/forgot-password", email, 1);

		assertProblem(browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", "short")), 400,
			"validation_failed");
		assertThat(browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", NEW_PASSWORD))
			.status()).isEqualTo(204);
		assertProblem(browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", NEW_PASSWORD)),
			400, "invalid_token");
	}

	@Test
	void anExpiredResetLinkIsRejected() throws Exception {
		String email = seedUser(true);
		String token = requestToken("/api/v1/auth/forgot-password", email, 1);
		jdbcTemplate.update("UPDATE user_tokens SET expires_at = now() - interval '1 second'");

		assertProblem(browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", NEW_PASSWORD)),
			410, "token_expired");
		assertThat(login(browser(), email, PASSWORD).status()).isEqualTo(200);
	}

	@Test
	void resettingAnUnverifiedAccountProvesTheMailbox() throws Exception {
		String email = seedUser(false);
		String token = requestToken("/api/v1/auth/forgot-password", email, 1);

		assertThat(browser().post("/api/v1/auth/reset-password", json("token", token, "newPassword", NEW_PASSWORD))
			.status()).isEqualTo(204);
		assertThat(login(browser(), email, NEW_PASSWORD).status()).isEqualTo(200);
	}

	@Test
	void disabledAccountsReceiveNothing() throws Exception {
		String email = seedUser(true);
		jdbcTemplate.update("UPDATE users SET disabled_at = now() WHERE email = ?", email);

		assertThat(browser().post("/api/v1/auth/forgot-password", json("email", email)).status()).isEqualTo(202);
		assertThat(mailpit().staysEmpty(email, Duration.ofSeconds(2))).isTrue();
	}

	@Test
	void malformedEmailsAreRejected() throws Exception {
		assertProblem(browser().post("/api/v1/auth/forgot-password", json("email", "not-an-email")), 400,
			"validation_failed");
	}

	@Test
	void repeatedRequestsForOneAddressAreThrottled() throws Exception {
		String email = seedUser(true);
		for (String path : List.of("/api/v1/auth/forgot-password", "/api/v1/auth/resend-verification")) {
			for (int i = 0; i < 3; i++) {
				assertThat(browser().post(path, json("email", email)).status()).isEqualTo(202);
			}
			Reply throttled = browser().post(path, json("email", email));
			assertProblem(throttled, 429, "too_many_requests");
			assertThat(Long.parseLong(throttled.retryAfter())).isPositive();
		}
	}

	@Test
	void requestsFromOneIpAreThrottledAcrossAddresses() throws Exception {
		for (int i = 0; i < 20; i++) {
			assertThat(browser().post("/api/v1/auth/forgot-password", json("email", "ip-" + i + "@example.com")).status())
				.isEqualTo(202);
		}
		assertProblem(browser().post("/api/v1/auth/forgot-password", json("email", "ip-next@example.com")), 429,
			"too_many_requests");
	}
}
