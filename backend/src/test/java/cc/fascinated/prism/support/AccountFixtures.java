package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.BrowserClient.Reply;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Seeds users straight into the database and signs them in through the real login endpoint, so API tests start from
 * a working session without going through the setup flow.
 */
public final class AccountFixtures {

	private static final String PASSWORD = "correct-horse-battery";

	/**
	 * A seeded user with an open session.
	 */
	public record Account(UUID id, BrowserClient client) {
	}

	private final int port;
	private final JdbcTemplate jdbcTemplate;
	private final PasswordEncoder passwordEncoder;

	public AccountFixtures(int port, JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder) {
		this.port = port;
		this.jdbcTemplate = jdbcTemplate;
		this.passwordEncoder = passwordEncoder;
	}

	/**
	 * Deletes every org, user and session so a test starts from an empty instance.
	 */
	public void reset() {
		jdbcTemplate.update("DELETE FROM orgs WHERE NOT system");
		jdbcTemplate.update("DELETE FROM users");
		jdbcTemplate.update("DELETE FROM spring_session");
	}

	public Account signUp() throws Exception {
		return signUp("USER");
	}

	/**
	 * Signs up an instance administrator.
	 */
	public Account signUpAdmin() throws Exception {
		return signUp("ADMIN");
	}

	private Account signUp(String role) throws Exception {
		String email = "user-" + UUID.randomUUID() + "@example.com";
		UUID id = jdbcTemplate.queryForObject("INSERT INTO users (email, email_verified_at, password_hash, display_name, role) "
			+ "VALUES (?, now(), ?, 'Seed', ?) RETURNING id", UUID.class, email, passwordEncoder.encode(PASSWORD), role);
		BrowserClient client = new BrowserClient(port);
		client.get("/api/v1/setup/status");
		Reply login = client.post("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
		assertThat(login.status()).isEqualTo(200);
		return new Account(id, client);
	}

	public UUID createOrg(Account owner) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs",
			"{\"name\":\"Acme\",\"slug\":\"org-" + UUID.randomUUID().toString().substring(0, 8) + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	public void addOrgMember(UUID orgId, Account account, String role) {
		jdbcTemplate.update("INSERT INTO org_members (org_id, user_id, role) VALUES (?, ?, ?)", orgId, account.id(), role);
	}
}
