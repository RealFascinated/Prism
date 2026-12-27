package cc.fascinated.prism.tenancy.project.task;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.analytics.usage.service.UsageFlushService;
import cc.fascinated.prism.platform.storage.ObjectStorage;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IconFixtures;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.MinecraftFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DeletionAndRetentionTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;
	@Autowired
	private ObjectStorage objectStorage;
	@Autowired
	private UsageFlushService usageFlushService;
	@Autowired
	private PropertyRegistryService propertyRegistryService;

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

		Account editor = accounts().signUp();
		accounts().addOrgMember(orgId, editor, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, doomed, orgId, editor, "EDITOR");
		assertThat(editor.client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(403);
		assertThat(accounts().signUp().client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(404);

		Reply notArchived = owner.client().delete("/api/v1/projects/" + doomed);
		assertThat(notArchived.status()).isEqualTo(409);
		assertThat(notArchived.body().get("code").asString()).isEqualTo("project_not_archived");

		assertThat(owner.client().post("/api/v1/projects/" + doomed + "/archive", "{}").status()).isEqualTo(200);
		assertThat(owner.client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(202);
		assertThat(owner.client().get("/api/v1/projects/" + doomed).status()).isEqualTo(404);
		assertThat(owner.client().delete("/api/v1/projects/" + doomed).status()).isEqualTo(404);
		assertThat(new IngestClient(port).postSingleEvent(key, "ping").status()).isEqualTo(401);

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

	private long postgresCount(String table, UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table + " WHERE project_id = ?", Long.class,
			projectId);
	}

	private String actorKindsSnapshot(UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT string_agg(kind || ':' || rules::text, ',' ORDER BY kind) "
			+ "FROM actor_kinds WHERE project_id = ?", String.class, projectId);
	}

	@Test
	void wipingProjectDataRemovesStoredRowsButKeepsTheProjectAndItsRegistrations() throws Exception {
		UUID orgId = accounts().createOrg(owner);
		UUID wiped = ProjectFixtures.createProject(owner, orgId, "Network", "wiped", 90, "minecraft");
		UUID survivor = ProjectFixtures.createProject(owner, orgId, "Web", "survivor", 90);
		String wipedKey = createKey(wiped);
		String survivorKey = createKey(survivor);
		UUID serverId = MinecraftFixtures.insertServer(jdbcTemplate, wiped, "lobby", null, null, null);
		String rulesBefore = actorKindsSnapshot(wiped);

		assertThat(new IngestClient(port).postSingleEvent(wipedKey, "ping").status()).isEqualTo(200);
		assertThat(new IngestClient(port).post(wipedKey, MetricFixtures.batch(List.of(
			MetricFixtures.counter("players", Map.of("server", serverId.toString()), Instant.now(), 3))))
			.status()).isEqualTo(200);
		assertThat(new IngestClient(port).postSingleEvent(survivorKey, "ping").status()).isEqualTo(200);
		Await.untilAsserted(() -> {
			assertThat(count("events", wiped)).isPositive();
			assertThat(count("events", survivor)).isPositive();
		});
		propertyRegistryService.refreshProject(wiped);
		propertyRegistryService.refreshProject(survivor);
		usageFlushService.flush();
		Await.untilAsserted(() -> {
			assertThat(postgresCount("event_definitions", wiped)).isPositive();
			assertThat(postgresCount("project_usage", wiped)).isPositive();
		});
		long survivorEvents = count("events", survivor);
		long survivorDefinitions = postgresCount("event_definitions", survivor);

		assertThat(owner.client().delete("/api/v1/projects/" + wiped + "/data").status()).isEqualTo(202);
		assertThat(owner.client().delete("/api/v1/projects/" + wiped + "/data").status()).isEqualTo(202);

		Await.untilAsserted(() -> {
			assertThat(count("events", wiped)).isZero();
			assertThat(count("events_hourly", wiped)).isZero();
			assertThat(count("metric_series", wiped)).isZero();
			assertThat(count("metric_samples", wiped)).isZero();
			assertThat(postgresCount("event_definitions", wiped)).isZero();
			assertThat(postgresCount("metric_kinds", wiped)).isZero();
			assertThat(postgresCount("project_usage", wiped)).isZero();
			assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM actor_kinds WHERE project_id = ? "
				+ "AND built_at IS NULL AND open_actors_initialized = FALSE", Long.class, wiped))
				.isEqualTo(postgresCount("actor_kinds", wiped));
		});
		assertThat(postgresCount("minecraft_servers", wiped)).isEqualTo(1);
		assertThat(actorKindsSnapshot(wiped)).isEqualTo(rulesBefore);
		assertThat(owner.client().get("/api/v1/projects/" + wiped).status()).isEqualTo(200);
		assertThat(count("events", survivor)).isEqualTo(survivorEvents);
		assertThat(postgresCount("event_definitions", survivor)).isEqualTo(survivorDefinitions);

		assertThat(new IngestClient(port).postSingleEvent(wipedKey, "ping").status()).isEqualTo(200);
		Await.untilAsserted(() -> assertThat(count("events", wiped)).isPositive());
		propertyRegistryService.refreshProject(wiped);
		assertThat(postgresCount("event_definitions", wiped)).isPositive();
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
