package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.crypto.HashUtils;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Creates projects, memberships and secret keys, either through the API or straight into the database.
 */
public final class ProjectFixtures {

	/**
	 * Creates a project in an org through the API as the given account.
	 */
	public static UUID createProject(Account account, UUID orgId, String slug) throws Exception {
		return createProject(account, orgId, slug, slug, null);
	}

	/**
	 * Creates a project in an org through the API with an explicit name, slug and retention.
	 *
	 * @param retentionDays the retention in days, or {@code null} for the default
	 */
	public static UUID createProject(Account account, UUID orgId, String name, String slug, Integer retentionDays)
		throws Exception {
		return createProject(account, orgId, name, slug, retentionDays, null);
	}

	/**
	 * Creates a project in an org through the API with an explicit name, slug, retention and type.
	 *
	 * @param retentionDays the retention in days, or {@code null} for the default
	 * @param type the project type, or {@code null} for the default type
	 */
	public static UUID createProject(Account account, UUID orgId, String name, String slug, Integer retentionDays,
		String type) throws Exception {
		Reply reply = account.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"" + name
			+ "\",\"slug\":\"" + slug + "\"" + (retentionDays == null ? "" : ",\"retentionDays\":" + retentionDays)
			+ (type == null ? "" : ",\"type\":\"" + type + "\"") + "}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	/**
	 * Registers a Paper server through the registration API with a project's secret key. The reply is returned unchecked,
	 * so callers can assert the accepted or refused outcome they expect.
	 *
	 * @param port the port the app listens on
	 * @param key the plaintext secret key of the server's project
	 * @param serverId the server id in the path
	 * @return the registration reply
	 */
	public static Reply registerServer(int port, String key, String serverId) throws Exception {
		return new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + serverId + "/registration", "{\"name\":\"lobby\",\"software\":\"paper\","
				+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
	}

	/**
	 * Adds an account to a project with a role, bypassing the invite flow.
	 */
	public static void addProjectMember(JdbcTemplate jdbcTemplate, UUID projectId, UUID orgId, Account account, String role) {
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, ?)",
			projectId, orgId, account.id(), role);
	}

	/**
	 * Inserts an org and a live project directly into the database, without an owner.
	 *
	 * @param jdbcTemplate used to insert the rows
	 * @param retentionDays the project retention in days
	 * @param archived whether the project starts archived
	 * @return the project id
	 */
	public static UUID seedProject(JdbcTemplate jdbcTemplate, int retentionDays, boolean archived) {
		UUID orgId = UUID.randomUUID();
		UUID projectId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO orgs (id, slug, name) VALUES (?, ?, 'Org')", orgId, "org-" + orgId);
		jdbcTemplate.update("INSERT INTO projects (id, org_id, slug, name, retention_days, archived_at) "
			+ "VALUES (?, ?, 'p', 'P', ?, ?)", projectId, orgId, retentionDays,
			archived ? Timestamp.from(Instant.now()) : null);
		return projectId;
	}

	/**
	 * Inserts an active secret API key for a project and returns the plaintext key for ingest calls.
	 *
	 * @param jdbcTemplate used to insert the key
	 * @param projectId the project the key belongs to
	 * @return the plaintext key
	 */
	public static String secretKey(JdbcTemplate jdbcTemplate, UUID projectId) {
		return apiKey(jdbcTemplate, projectId, null, "SECRET", false, new String[0]).key();
	}

	public record Seeded(UUID projectId, String key) {
	}

	public record ApiKey(UUID id, String key) {
	}

	public record Tenant(Account owner, UUID orgId, UUID projectId) {
	}

	/**
	 * Inserts an org and a live project with a fresh secret key, for tests that only need ingest access.
	 *
	 * @param jdbcTemplate used to insert the rows
	 * @return the project id and plaintext key
	 */
	public static Seeded seedProjectWithKey(JdbcTemplate jdbcTemplate) {
		return seedProjectWithKey(jdbcTemplate, 30, false);
	}

	/**
	 * Inserts an org and a project with a fresh secret key.
	 *
	 * @param jdbcTemplate used to insert the rows
	 * @param retentionDays the project retention in days
	 * @param archived whether the project starts archived
	 * @return the project id and plaintext key
	 */
	public static Seeded seedProjectWithKey(JdbcTemplate jdbcTemplate, int retentionDays, boolean archived) {
		UUID projectId = seedProject(jdbcTemplate, retentionDays, archived);
		return new Seeded(projectId, secretKey(jdbcTemplate, projectId));
	}

	/**
	 * Inserts an API key and returns its id and plaintext key, for ingest calls and later assertions.
	 *
	 * @param jdbcTemplate used to insert the key
	 * @param projectId the project the key belongs to
	 * @param keyId the key id, or {@code null} to generate one
	 * @param kind the key kind, such as {@code PUBLIC}
	 * @param revoked whether the key starts revoked
	 * @param origins the allowed origins of a public key
	 * @return the new key's id and plaintext
	 */
	public static ApiKey apiKey(JdbcTemplate jdbcTemplate, UUID projectId, UUID keyId, String kind, boolean revoked,
		String[] origins) {
		UUID id = keyId == null ? UUID.randomUUID() : keyId;
		String key = "prism_" + id;
		jdbcTemplate.update("INSERT INTO api_keys (id, project_id, name, kind, key_prefix, key_hash, allowed_origins, "
			+ "revoked_at) VALUES (?, ?, 'k', ?, 'prism_', ?, ?, ?)", id, projectId, kind, HashUtils.sha256(key), origins,
			revoked ? Timestamp.from(Instant.now()) : null);
		return new ApiKey(id, key);
	}
}
