package cc.fascinated.prism.tenancy.project.task;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.platform.storage.ObjectStorage;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IconFixtures;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import com.clickhouse.client.api.Client;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DeletionAndRetentionTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;
	@Autowired
	private ObjectStorage objectStorage;

	@Autowired
	private ProjectCleanupService projectCleanup;

	private Account owner;

	@BeforeEach
	void resetState() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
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
		return new IngestClient(port).postSingleEvent(key, "ping").status();
	}

	@Test
	void deletingAProjectRequiresArchiveAndRemovesOnlyItsData() throws Exception {
		UUID orgId = accounts().createOrg(owner);
		UUID doomed = ProjectFixtures.createProject(owner, orgId, "Web", "doomed", 90);
		UUID survivor = ProjectFixtures.createProject(owner, orgId, "Web", "survivor", 90);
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

		Await.untilAsserted(() -> {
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
	@Disabled("bug: E01")
	void regressionProjectDeletionRemovesMetricSeriesSamplesBucketsAndRollups() throws Exception {
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Web", "metrics", 90);
		String point = "SELECT {id:UUID}, 'latency', 1, ";
		String timestamp = "toDateTime64('2026-12-01 12:00:00', 3, 'UTC')";
		Map<String, Object> parameters = Map.of("id", projectId.toString());
		clickHouse.execute("INSERT INTO metric_series " + point + "'histogram', map(), " + timestamp + ", "
			+ timestamp, parameters).join();
		clickHouse.execute("INSERT INTO metric_samples " + point + timestamp + ", 1000, 2, 1, 0, 2, 2",
			parameters).join();
		clickHouse.execute("INSERT INTO metric_buckets " + point + timestamp + ", 36, 1", parameters).join();

		List<String> tables = List.of("metric_series", "metric_samples", "metric_buckets", "metric_samples_5m",
			"metric_buckets_5m", "metric_samples_1h", "metric_buckets_1h", "metric_samples_1d", "metric_buckets_1d");
		assertThat(tables).allSatisfy((table) -> assertThat(count(table, projectId)).as(table).isPositive());
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = TIMESTAMPTZ '2026-12-02 00:00:00+00' "
			+ "WHERE id = ?", projectId);

		projectCleanup.deleteProject(projectId);

		assertThat(projectRowExists(projectId)).isFalse();
		assertThat(tables).allSatisfy((table) -> assertThat(count(table, projectId)).as(table).isZero());
	}

	@Test
	void onlyProjectAdminsMayDelete() throws Exception {
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Web", "web", 90);
		Account member = accounts().signUp();
		accounts().addOrgMember(orgId, member, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, member, "EDITOR");
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(200);

		assertThat(member.client().delete("/api/v1/projects/" + projectId).status()).isEqualTo(403);
		assertThat(accounts().signUp().client().delete("/api/v1/projects/" + projectId).status()).isEqualTo(404);
		assertThat(projectRowExists(projectId)).isTrue();
	}

	@Test
	void deletingAnOrgRemovesAllItsProjectsAndEvents() throws Exception {
		UUID orgId = accounts().createOrg(owner);
		UUID first = ProjectFixtures.createProject(owner, orgId, "Web", "first", 90);
		UUID second = ProjectFixtures.createProject(owner, orgId, "Web", "second", 90);
		UUID otherOrgId = accounts().createOrg(owner);
		UUID untouched = ProjectFixtures.createProject(owner, otherOrgId, "Web", "untouched", 90);
		insertEvents(first);
		insertEvents(second);
		insertEvents(untouched);
		setIcon(first);
		setIcon(untouched);

		Account admin = accounts().signUp();
		accounts().addOrgMember(orgId, admin, "ADMIN");
		assertThat(admin.client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(403);
		assertThat(accounts().signUp().client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(404);

		assertThat(owner.client().delete("/api/v1/orgs/" + orgId).status()).isEqualTo(202);
		assertThat(owner.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(owner.client().get("/api/v1/orgs/" + orgId + "/projects").status()).isEqualTo(404);
		assertThat(owner.client().get("/api/v1/projects/" + first).status()).isEqualTo(404);

		Await.untilAsserted(() -> {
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
		UUID orgId = accounts().createOrg(owner);
		UUID changed = ProjectFixtures.createProject(owner, orgId, "Web", "changed", 90);
		UUID other = ProjectFixtures.createProject(owner, orgId, "Web", "other", 90);
		insertEvents(changed);
		insertEvents(other);
		assertThat(storedRetention("events_hourly", changed)).isEqualTo(90);

		Reply patched = owner.client().patch("/api/v1/projects/" + changed, "{\"retentionDays\":30}");
		assertThat(patched.status()).isEqualTo(200);

		Await.untilAsserted(() -> {
			assertThat(storedRetention("events", changed)).isEqualTo(30);
			assertThat(storedRetention("events_hourly", changed)).isEqualTo(30);
		});
		assertThat(storedRetention("events", other)).isEqualTo(90);
		assertThat(storedRetention("events_hourly", other)).isEqualTo(90);
	}
}
