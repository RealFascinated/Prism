package cc.fascinated.prism.identity.auth.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.identity.auth.service.TwoFactorService;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MailpitClient.Mail;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import tools.jackson.databind.JsonNode;

class TwoFactorEndpointTests extends IntegrationTestBase {

	private static final String PASSWORD = "correct-horse-battery";
	private static final String CODE_FORMAT = "[2-9a-hj-km-np-z]{5}-[2-9a-hj-km-np-z]{5}";

	@Autowired
	private RedisConnectionFactory redisConnectionFactory;
	@Autowired
	private TwoFactorService twoFactorService;
	@Autowired
	private DataSource dataSource;

	@BeforeEach
	void resetState() {
		jdbcTemplate.update("DELETE FROM users");
		jdbcTemplate.update("DELETE FROM user_tokens");
		jdbcTemplate.update("DELETE FROM spring_session");
		redisConnectionFactory.getConnection().serverCommands().flushAll();
	}

	private record Enrolled(String email, String secret, List<String> recoveryCodes, BrowserClient client) {
	}

	private String seedUser() {
		String email = "user-" + UUID.randomUUID() + "@example.com";
		jdbcTemplate.update("INSERT INTO users (email, email_verified_at, password_hash, display_name, role) "
			+ "VALUES (?, now(), ?, 'Seed', 'USER')", email, passwordEncoder.encode(PASSWORD));
		return email;
	}

	private BrowserClient signIn(String email) throws Exception {
		BrowserClient client = anonymous();
		assertThat(client.post("/api/v1/auth/login", credentials(email, PASSWORD)).status()).isEqualTo(200);
		return client;
	}

	private static String credentials(String email, String password) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
	}

	private static String codeAt(String secret, long offsetSeconds) {
		return new TOTPGenerator.Builder(secret).build().at(Instant.now().plusSeconds(offsetSeconds));
	}

	private static String wrongCode(String secret) {
		String valid = List.of(-30L, 0L, 30L).stream().map((offset) -> codeAt(secret, offset))
			.reduce("", (all, next) -> all + next);
		for (int candidate = 0; candidate < 1_000_000; candidate++) {
			String code = String.format("%06d", candidate);
			if (!valid.contains(code)) {
				return code;
			}
		}
		throw new IllegalStateException();
	}

	private Enrolled enrol() throws Exception {
		String email = seedUser();
		BrowserClient client = signIn(email);
		String secret = client.post("/api/v1/auth/2fa/setup", "{}").body().get("secret").asString();
		Reply enabled = client.post("/api/v1/auth/2fa/enable", "{\"code\":\"" + codeAt(secret, -30) + "\"}");
		assertThat(enabled.status()).isEqualTo(200);
		List<String> codes = new ArrayList<>();
		enabled.body().get("recoveryCodes").forEach((code) -> codes.add(code.asString()));
		return new Enrolled(email, secret, codes, client);
	}

	private String challenge(String email) throws Exception {
		return challenge(anonymous(), email);
	}

	private String challenge(BrowserClient client, String email) throws Exception {
		Reply reply = client.post("/api/v1/auth/login", credentials(email, PASSWORD));
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("twoFactorRequired").asBoolean()).isTrue();
		return reply.body().get("challengeToken").asString();
	}

	private static String second(String challengeToken, String field, String value) {
		return "{\"challengeToken\":\"" + challengeToken + "\",\"" + field + "\":\"" + value + "\"}";
	}

	@Test
	void enrolmentStoresAnEncryptedSecretAndHashedRecoveryCodes() throws Exception {
		String email = seedUser();
		BrowserClient client = signIn(email);
		assertThat(client.get("/api/v1/auth/2fa").body().get("enabled").asBoolean()).isFalse();

		Reply setup = client.post("/api/v1/auth/2fa/setup", "{}");
		assertThat(setup.status()).isEqualTo(200);
		String secret = setup.body().get("secret").asString();
		assertThat(setup.body().get("otpauthUri").asString()).startsWith("otpauth://totp/Prism:")
			.contains("secret=" + secret).contains("issuer=Prism").contains("digits=6").contains("period=30");
		assertThat(client.get("/api/v1/auth/2fa").body().get("enabled").asBoolean()).isFalse();
		byte[] stored = jdbcTemplate.queryForObject("SELECT totp_secret_encrypted FROM users WHERE email = ?",
			byte[].class, email);
		assertThat(new String(stored, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(secret);
		assertThat(stored[0]).isEqualTo((byte) "test".length());

		assertProblem(client.post("/api/v1/auth/2fa/enable", "{\"code\":\"" + wrongCode(secret) + "\"}"), 400,
			"invalid_two_factor_code");
		Reply enabled = client.post("/api/v1/auth/2fa/enable", "{\"code\":\"" + codeAt(secret, 0) + "\"}");
		assertThat(enabled.status()).isEqualTo(200);
		JsonNode codes = enabled.body().get("recoveryCodes");
		assertThat(codes).hasSize(10);
		codes.forEach((code) -> assertThat(code.asString()).matches(CODE_FORMAT));
		assertThat(codes.get(0).asString()).isNotEqualTo(codes.get(1).asString());

		JsonNode status = client.get("/api/v1/auth/2fa").body();
		assertThat(status.get("enabled").asBoolean()).isTrue();
		assertThat(status.get("recoveryCodesRemaining").asInt()).isEqualTo(10);
		List<String> hashes = jdbcTemplate.queryForList("SELECT code_hash FROM user_recovery_codes", String.class);
		assertThat(hashes).hasSize(10).allMatch((hash) -> hash.startsWith("$argon2id$"));
		assertThat(mailpit().awaitMails(email, 1).getFirst().subject()).contains("turned on");
	}

	@Test
	void stateErrorsUseTheirOwnCodes() throws Exception {
		String email = seedUser();
		BrowserClient client = signIn(email);
		assertProblem(client.post("/api/v1/auth/2fa/enable", "{\"code\":\"123456\"}"), 409,
			"two_factor_setup_required");
		assertProblem(client.post("/api/v1/auth/2fa/disable",
			"{\"password\":\"" + PASSWORD + "\",\"code\":\"123456\"}"), 409, "two_factor_not_enabled");
		assertProblem(client.post("/api/v1/auth/2fa/recovery-codes/regenerate",
			"{\"password\":\"" + PASSWORD + "\",\"code\":\"123456\"}"), 409, "two_factor_not_enabled");

		Enrolled enrolled = enrol();
		assertProblem(enrolled.client().post("/api/v1/auth/2fa/setup", "{}"), 409, "two_factor_already_enabled");
		assertProblem(enrolled.client().post("/api/v1/auth/2fa/enable",
			"{\"code\":\"" + codeAt(enrolled.secret(), 30) + "\"}"), 409, "two_factor_already_enabled");
	}

	@Test
	void enablingEndsOtherSessionsButKeepsTheCurrentOne() throws Exception {
		String email = seedUser();
		BrowserClient other = signIn(email);
		BrowserClient current = signIn(email);
		String secret = current.post("/api/v1/auth/2fa/setup", "{}").body().get("secret").asString();
		current.post("/api/v1/auth/2fa/enable", "{\"code\":\"" + codeAt(secret, 0) + "\"}");

		assertThat(current.get("/api/v1/auth/me").status()).isEqualTo(200);
		assertThat(other.get("/api/v1/auth/me").status()).isEqualTo(401);
	}

	@Test
	void loginWithTwoFactorIsTwoSteps() throws Exception {
		Enrolled enrolled = enrol();
		BrowserClient client = anonymous();
		String challengeToken = challenge(client, enrolled.email());
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(401);
		List<byte[]> hashes = jdbcTemplate.query("SELECT token_hash FROM user_tokens WHERE kind = 'TWO_FACTOR_CHALLENGE'",
			(row, index) -> row.getBytes(1));
		assertThat(hashes).hasSize(1);
		assertThat(hashes.getFirst()).isEqualTo(HashUtils.sha256(challengeToken));

		assertProblem(client.post("/api/v1/auth/login/2fa", second(challengeToken, "code", wrongCode(enrolled.secret()))),
			400, "invalid_two_factor_code");
		Reply done = client.post("/api/v1/auth/login/2fa", second(challengeToken, "code", codeAt(enrolled.secret(), 30)));
		assertThat(done.status()).isEqualTo(200);
		assertThat(done.body().get("email").asString()).isEqualTo(enrolled.email());
		assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(200);

		assertProblem(anonymous().post("/api/v1/auth/login/2fa",
			second(challengeToken, "code", codeAt(enrolled.secret(), 60))), 401, "invalid_challenge");
		assertProblem(anonymous().post("/api/v1/auth/login/2fa", second("unknown", "code", "123456")), 401,
			"invalid_challenge");
	}

	@Test
	void aFailedAttemptNeedsOnlyOneConnection() throws Exception {
		Enrolled enrolled = enrol();
		String challengeToken = challenge(enrolled.email());
		HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
		List<Connection> heldConnections = new ArrayList<>();
		try {
			for (int index = 1; index < pool.getMaximumPoolSize(); index++) { // leave one connection free
				heldConnections.add(pool.getConnection());
			}
			assertProblem(anonymous().post("/api/v1/auth/login/2fa",
				second(challengeToken, "code", wrongCode(enrolled.secret()))), 400, "invalid_two_factor_code");
		} finally {
			for (Connection connection : heldConnections) {
				connection.close();
			}
		}
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM audit_events WHERE action = 'user.login_failed' "
			+ "AND actor_email = ? AND detail->>'method' = 'two_factor'", Integer.class, enrolled.email())).isOne();

		assertThat(anonymous().post("/api/v1/auth/login/2fa",
			second(challengeToken, "code", codeAt(enrolled.secret(), 30))).status()).isEqualTo(200);
	}

	@Test
	void anExpiredChallengeIsRejected() throws Exception {
		Enrolled enrolled = enrol();
		String challengeToken = challenge(enrolled.email());
		jdbcTemplate.update("UPDATE user_tokens SET expires_at = now() - interval '1 minute'");

		assertProblem(anonymous().post("/api/v1/auth/login/2fa",
			second(challengeToken, "code", codeAt(enrolled.secret(), 30))), 401, "invalid_challenge");
	}

	@Test
	void aTotpCodeCannotBeUsedTwice() throws Exception {
		Enrolled enrolled = enrol();
		String used = codeAt(enrolled.secret(), 0);
		assertThat(anonymous().post("/api/v1/auth/login/2fa", second(challenge(enrolled.email()), "code", used)).status())
			.isEqualTo(200);

		assertProblem(anonymous().post("/api/v1/auth/login/2fa", second(challenge(enrolled.email()), "code", used)),
			400, "invalid_two_factor_code");
		assertProblem(anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "code", codeAt(enrolled.secret(), -30))), 400, "invalid_two_factor_code");
		assertThat(anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "code", codeAt(enrolled.secret(), 30))).status()).isEqualTo(200);
	}

	@Test
	void theCodeUsedToEnableCannotLogInAfterwards() throws Exception {
		String email = seedUser();
		BrowserClient client = signIn(email);
		String secret = client.post("/api/v1/auth/2fa/setup", "{}").body().get("secret").asString();
		String code = codeAt(secret, 0);
		client.post("/api/v1/auth/2fa/enable", "{\"code\":\"" + code + "\"}");

		assertProblem(anonymous().post("/api/v1/auth/login/2fa", second(challenge(email), "code", code)), 400,
			"invalid_two_factor_code");
	}

	@Test
	void aRecoveryCodeWorksOnce() throws Exception {
		Enrolled enrolled = enrol();
		String recoveryCode = enrolled.recoveryCodes().getFirst();
		String sloppy = recoveryCode.replace("-", "").toUpperCase();

		Reply first = anonymous().post("/api/v1/auth/login/2fa", second(challenge(enrolled.email()), "recoveryCode", sloppy));
		assertThat(first.status()).isEqualTo(200);
		assertProblem(anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "recoveryCode", recoveryCode)), 400, "invalid_two_factor_code");

		BrowserClient signedIn = signInWithRecovery(enrolled, enrolled.recoveryCodes().get(1));
		assertThat(signedIn.get("/api/v1/auth/2fa").body().get("recoveryCodesRemaining").asInt()).isEqualTo(8);
	}

	private BrowserClient signInWithRecovery(Enrolled enrolled, String recoveryCode) throws Exception {
		BrowserClient client = anonymous();
		String challengeToken = challenge(client, enrolled.email());
		assertThat(client.post("/api/v1/auth/login/2fa", second(challengeToken, "recoveryCode", recoveryCode)).status())
			.isEqualTo(200);
		return client;
	}

	@Test
	void sendingBothOrNeitherCodeIsRejected() throws Exception {
		Enrolled enrolled = enrol();
		String challengeToken = challenge(enrolled.email());

		assertProblem(anonymous().post("/api/v1/auth/login/2fa", "{\"challengeToken\":\"" + challengeToken + "\"}"), 400,
			"validation_failed");
		assertProblem(anonymous().post("/api/v1/auth/login/2fa", "{\"challengeToken\":\"" + challengeToken
			+ "\",\"code\":\"123456\",\"recoveryCode\":\"aaaaa-aaaaa\"}"), 400, "validation_failed");
	}

	@Test
	void wrongSecondFactorsLockTheAccountEvenWithAPasswordThatKeepsSucceeding() throws Exception {
		Enrolled enrolled = enrol();
		String wrong = wrongCode(enrolled.secret());
		for (int attempt = 0; attempt < 5; attempt++) {
			assertProblem(anonymous().post("/api/v1/auth/login/2fa", second(challenge(enrolled.email()), "code", wrong)),
				400, "invalid_two_factor_code");
		}

		Reply locked = anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "code", codeAt(enrolled.secret(), 30)));
		assertProblem(locked, 429, "account_locked");
		assertThat(locked.retryAfter()).isNotNull();
	}

	@Test
	void disablingNeedsThePasswordAndASecondFactor() throws Exception {
		Enrolled enrolled = enrol();
		BrowserClient client = enrolled.client();
		assertProblem(client.post("/api/v1/auth/2fa/disable",
			"{\"password\":\"wrong-password-here\",\"code\":\"" + codeAt(enrolled.secret(), 30) + "\"}"), 400,
			"invalid_password");
		assertProblem(client.post("/api/v1/auth/2fa/disable",
			"{\"password\":\"" + PASSWORD + "\",\"code\":\"" + wrongCode(enrolled.secret()) + "\"}"), 400,
			"invalid_two_factor_code");
		assertProblem(client.post("/api/v1/auth/2fa/disable", "{\"password\":\"" + PASSWORD + "\"}"), 400,
			"validation_failed");

		Reply disabled = client.post("/api/v1/auth/2fa/disable", "{\"password\":\"" + PASSWORD
			+ "\",\"recoveryCode\":\"" + enrolled.recoveryCodes().getFirst() + "\"}");
		assertThat(disabled.status()).isEqualTo(204);
		assertThat(client.get("/api/v1/auth/2fa").body().get("enabled").asBoolean()).isFalse();
		assertThat(jdbcTemplate.queryForObject("SELECT totp_secret_encrypted IS NULL AND totp_enabled_at IS NULL "
			+ "AND totp_last_counter IS NULL FROM users WHERE email = ?", Boolean.class, enrolled.email())).isTrue();
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_recovery_codes", Integer.class)).isZero();
		assertThat(mailpit().awaitMails(enrolled.email(), 2)).extracting(Mail::subject)
			.anyMatch((subject) -> subject.contains("turned off"));

		Reply login = anonymous().post("/api/v1/auth/login", credentials(enrolled.email(), PASSWORD));
		assertThat(login.body().has("twoFactorRequired")).isFalse();
		assertThat(login.body().get("email").asString()).isEqualTo(enrolled.email());
	}

	@Test
	void regeneratingReplacesTheRecoveryCodes() throws Exception {
		Enrolled enrolled = enrol();
		BrowserClient client = enrolled.client();
		assertProblem(client.post("/api/v1/auth/2fa/recovery-codes/regenerate",
			"{\"password\":\"" + PASSWORD + "\",\"code\":\"" + wrongCode(enrolled.secret()) + "\"}"), 400,
			"invalid_two_factor_code");

		Reply regenerated = client.post("/api/v1/auth/2fa/recovery-codes/regenerate",
			"{\"password\":\"" + PASSWORD + "\",\"code\":\"" + codeAt(enrolled.secret(), 30) + "\"}");
		assertThat(regenerated.status()).isEqualTo(200);
		JsonNode codes = regenerated.body().get("recoveryCodes");
		assertThat(codes).hasSize(10);
		codes.forEach((code) -> assertThat(code.asString()).matches(CODE_FORMAT));
		assertThat(client.get("/api/v1/auth/2fa").body().get("recoveryCodesRemaining").asInt()).isEqualTo(10);

		assertProblem(anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "recoveryCode", enrolled.recoveryCodes().getFirst())), 400,
			"invalid_two_factor_code");
		assertThat(anonymous().post("/api/v1/auth/login/2fa",
			second(challenge(enrolled.email()), "recoveryCode", codes.get(0).asString())).status()).isEqualTo(200);
	}

	@Test
	void theAdministratorResetClearsTwoFactorSessionsAndLockouts() throws Exception {
		Enrolled enrolled = enrol();
		String wrong = wrongCode(enrolled.secret());
		for (int attempt = 0; attempt < 5; attempt++) {
			anonymous().post("/api/v1/auth/login/2fa", second(challenge(enrolled.email()), "code", wrong));
		}

		assertThat(twoFactorService.reset("nobody@example.com")).isFalse();
		assertThat(twoFactorService.reset(enrolled.email().toUpperCase())).isTrue();

		assertThat(enrolled.client().get("/api/v1/auth/me").status()).isEqualTo(401);
		assertThat(jdbcTemplate.queryForObject("SELECT totp_secret_encrypted IS NULL AND totp_enabled_at IS NULL "
			+ "FROM users WHERE email = ?", Boolean.class, enrolled.email())).isTrue();
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM user_recovery_codes", Integer.class)).isZero();
		Reply login = anonymous().post("/api/v1/auth/login", credentials(enrolled.email(), PASSWORD));
		assertThat(login.status()).isEqualTo(200);
		assertThat(login.body().get("email").asString()).isEqualTo(enrolled.email());
		assertThat(mailpit().awaitMails(enrolled.email(), 2)).extracting(Mail::subject)
			.anyMatch((subject) -> subject.contains("turned off"));
	}
}
