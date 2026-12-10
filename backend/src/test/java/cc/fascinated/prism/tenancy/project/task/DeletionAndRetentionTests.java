package cc.fascinated.prism.tenancy.project.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import cc.fascinated.prism.platform.storage.ObjectStorage;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IconFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class DeletionAndRetentionTests extends IntegrationTestBase {

	private static final Duration DEADLINE = Duration.ofSeconds(60);

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private Client clickHouse;
	@Autowired
	private ObjectStorage objectStorage;

	private AccountFixtures accounts;
	private Account owner;

	@BeforeEach
	void resetState() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
	}

	private UUID createProject(UUID orgId, String slug) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"" + slug + "\",\"retentionDays\":90}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private void insertEvents(UUID projectId) {
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days) VALUES ('"
			+ projectId + "', 'ping', now(), 90), ('" + projectId + "', 'pong', now(), 90)").join();
	}

	private long count(String table, UUID projectId) {
		return clickHouse.queryAll("SELECT count() AS total FROM " + table + " WHERE project_id = {id:UUID}",
			Map.of("id", projectId.toString())).getFirst().getLong("total");
	}

	private long storedRetention(String table, UUID projectId) {
		return clickHouse.queryAll("SELECT max(retention_days) AS days FROM " + table
			+ " WHERE project_id = {id:UUID}", Map.of("id", projectId.toString())).getFirst().getLong("days");
	}

	private boolean projectRowExists(UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT EXISTS (SELECT 1 FROM projects WHERE id = ?)", Boolean.class,
			projectId);
	}

	private void setIcon(UUID projectId) throws Exception {
		Reply reply = owner.client().putFile("/api/v1/projects/" + projectId + "/icon", "file", "icon.png",
			"image/png", IconFixtures.png(64, 64));
		assertThat(reply.status()).isEqualTo(200);
		assertThat(objectStorage.get(iconKey(projectId))).isPresent();
	}

	private static String iconKey(UUID projectId) {
		return "project-icons/" + projectId + ".webp";
	}

	private String createKey(UUID projectId) throws Exception {
		Reply created = owner.client().post("/api/v1/projects/" + projectId + "/api-keys",
			"{\"name\":\"Backend\",\"kind\":\"SECRET\"}");
		assertThat(created.status()).isEqualTo(201);
		return created.body().get("key").asString();
	}

	private int ingestStatus(String key) throws Exception {
		String body = "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now()
			+ "\",\"events\":[{\"event_name\":\"ping\"}]}";
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
			.header("Content-Type", "application/json").header("Authorization", "Bearer " + key)
			.POST(HttpRequest.BodyPublishers.ofString(body)).build();
		return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
	}

	@Test
	void deletingAProjectRequiresArchiveAndRemovesOnlyItsData() throws Exception {
		UUID orgId = accounts.createOrg(owner);
		UUID doomed = createProject(orgId, "doomed");
		UUID survivor = createProject(orgId, "survivor");
		String key = createKey(doomed);
		insertEvents(doomed);
		insertEvents(survivor);
		setIcon(doomed);
		setIcon(survivor);
		assertThat(count("events_hourly", doomed)).isPositive();

		Reply notArchived = owner.client().delete("/api/v1/projects/" + doomed);
		assertThat(notArchived.status()).isEqualTo(409);
		assertThat(notArchived.body().get("code").asString()).isEqualTo("project_not_archived");

		assertThat(owner.client().post("/api/v1/projects/" + doomed + "/archive", "{}").status()).isEqualTo(200);
		assertThat(owner.client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(202);
		assertThat(owner.client().get("/api/v1/projects/" + doomed).status()).isEqualTo(404);
		assertThat(owner.client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(404);
		assertThat(ingestStatus(key)).isEqualTo(401);

		await().atMost(DEADLINE).untilAsserted(() -> {
			assertThat(projectRowExists(doomed)).isFalse();
			assertThat(count("events", doomed)).isZero();
			assertThat(count("events_hourly", doomed)).isZero();
			assertThat(objectStorage.get(iconKey(doomed))).isEmpty();
		});
		assertThat(objectStorage.get(iconKey(survivor))).isPresent();
		assertThat(count("events", survivor)).isEqualTo(2);
		assertThat(count("events_hourly", survivor)).isPositive();
		assertThat(owner.client().get("/api/v1/projects/" + survivor).status()).isEqualTo(200);
	}

	@Test
	void onlyProjectAdminsMayDelete() throws Exception {
		UUID orgId = accounts.createOrg(owner);
		UUID projectId = createProject(orgId, "web");
		Account member = accounts.signUp();
		accounts.addOrgMember(orgId, member, "MEMBER");
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, 'EDITOR')",
			projectId, orgId, member.id());
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(200);

		assertThat(member.client().delete("/api/v1/projects/" + projectId).status()).isEqualTo(403);
		assertThat(accounts.signUp().client().delete("/api/v1/projects/" + projectId).status()).isEqualTo(404);
		assertThat(projectRowExists(projectId)).isTrue();
	}

	@Test
	void deletingAnOrgRemovesAllItsProjectsAndEvents() throws Exception {
		UUID orgId = accounts.createOrg(owner);
		UUID first = createProject(orgId, "first");
		UUID second = createProject(orgId, "second");
		UUID otherOrgId = accounts.createOrg(owner);
		UUID untouched = createProject(otherOrgId, "untouched");
		insertEvents(first);
		insertEvents(second);
		insertEvents(untouched);
		setIcon(first);
		setIcon(untouched);

		Account admin = accounts.signUp();
		accounts.addOrgMember(orgId, admin, "ADMIN");
		assertThat(admin.client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(403);
		assertThat(accounts.signUp().client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(404);

		assertThat(owner.client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(202);
		assertThat(owner.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(owner.client().get("/api/v1/orgs/" + orgId + "/projects").status()).isEqualTo(404);
		assertThat(owner.client().get("/api/v1/projects/" + first).status()).isEqualTo(404);

		await().atMost(DEADLINE).untilAsserted(() -> {
			assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM orgs WHERE id = ?", Integer.class, orgId))
				.isZero();
			assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM projects WHERE org_id = ?", Integer.class,
				orgId)).isZero();
			assertThat(count("events", first) + count("events", second)).isZero();
			assertThat(count("events_hourly", first) + count("events_hourly", second)).isZero();
			assertThat(objectStorage.get(iconKey(first))).isEmpty();
		});
		assertThat(objectStorage.get(iconKey(untouched))).isPresent();
		assertThat(count("events", untouched)).isEqualTo(2);
		assertThat(owner.client().get("/api/v1/orgs/" + otherOrgId).status()).isEqualTo(200);
	}

	@Test
	void changingRetentionRewritesStoredRetention() throws Exception {
		UUID orgId = accounts.createOrg(owner);
		UUID changed = createProject(orgId, "changed");
		UUID other = createProject(orgId, "other");
		insertEvents(changed);
		insertEvents(other);
		assertThat(storedRetention("events_hourly", changed)).isEqualTo(90);

		Reply patched = owner.client().patch("/api/v1/projects/" + changed, "{\"retentionDays\":30}");
		assertThat(patched.status()).isEqualTo(200);

		await().atMost(DEADLINE).untilAsserted(() -> {
			assertThat(storedRetention("events", changed)).isEqualTo(30);
			assertThat(storedRetention("events_hourly", changed)).isEqualTo(30);
		});
		assertThat(storedRetention("events", other)).isEqualTo(90);
		assertThat(storedRetention("events_hourly", other)).isEqualTo(90);
	}
}
