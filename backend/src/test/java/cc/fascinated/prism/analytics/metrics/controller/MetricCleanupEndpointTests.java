package cc.fascinated.prism.analytics.metrics.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.DashboardFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * The cleanup endpoints against real ClickHouse and Postgres. Series and points are inserted directly so they can be
 * older than ingest accepts; the rollups fill through the real materialized views.
 */
class MetricCleanupEndpointTests extends IntegrationTestBase {

	private static final DateTimeFormatter CLICKHOUSE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
		.withZone(ZoneOffset.UTC);
	private static final List<String> ALL_TABLES = List.of("metric_series", "metric_samples", "metric_buckets",
		"metric_samples_5m", "metric_samples_1h", "metric_samples_1d", "metric_buckets_5m", "metric_buckets_1h",
		"metric_buckets_1d");
	private static final List<String> POINT_TABLES = ALL_TABLES.subList(1, ALL_TABLES.size());

	@Autowired
	private Client clickHouse;

	private Account owner;
	private Account editor;
	private Account outsider;
	private UUID orgId;
	private UUID projectId;
	private UUID otherProjectId;
	private Instant oldTime;
	private Instant recent;
	private final Map<String, List<String>> pendingRows = new LinkedHashMap<>();

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		editor = accounts().signUp();
		outsider = accounts().signUp();
		orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, editor, "MEMBER");
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		otherProjectId = ProjectFixtures.createProject(owner, orgId, "other");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, editor, "EDITOR");
		oldTime = Instant.now().minus(100, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(6, ChronoUnit.HOURS);
		// 06:00 keeps the series 1 day earlier on the same UTC day at any run hour, so the daily rollup is hour-independent.
		recent = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);
		for (UUID project : List.of(projectId, otherProjectId)) {
			series(project, "old_unused", 1, "{'host':'a'}", oldTime);
			series(project, "old_unused", 2, "{'host':'b'}", oldTime.minus(1, ChronoUnit.DAYS));
			samples(project, "old_unused", 1, oldTime, 3);
			samples(project, "old_unused", 2, oldTime.minus(1, ChronoUnit.DAYS), 2);
			buckets(project, "old_unused", 1, oldTime);
			series(project, "old_used", 3, "{}", oldTime);
			samples(project, "old_used", 3, oldTime, 1);
			series(project, "fresh", 4, "{}", recent);
			samples(project, "fresh", 4, recent, 1);
		}
		insertPendingRows();
		Reply dashboard = owner.client().post("/api/v1/projects/" + projectId + "/dashboards",
			DashboardFixtures.body("Used", DashboardFixtures.definition("[{\"id\":\"p1\",\"title\":\"Used\",\"type\":\"stat\","
				+ "\"grid\":{\"x\":0,\"y\":0,\"w\":6,\"h\":4},\"query\":{\"source\":\"metrics\",\"metric\":\"old_used\","
				+ "\"aggregation\":\"sum\"},\"display\":{\"reduce\":\"sum\"}}]")));
		assertThat(dashboard.status()).as(String.valueOf(dashboard.body())).isEqualTo(201);
	}

	private void execute(String sql) throws Exception {
		clickHouse.execute(sql).get(30, TimeUnit.SECONDS).close();
	}

	private void series(UUID project, String metric, long fingerprint, String labels, Instant lastSeen) {
		pendingRows.computeIfAbsent("metric_series (project_id, metric, fingerprint, kind, labels, first_seen, last_seen)",
			(table) -> new ArrayList<>()).add("('" + project + "', '" + metric + "', " + fingerprint + ", 'counter', "
			+ labels + ", '" + CLICKHOUSE_TIME.format(lastSeen.minus(1, ChronoUnit.HOURS)) + "', '"
			+ CLICKHOUSE_TIME.format(lastSeen) + "')");
	}

	private void samples(UUID project, String metric, long fingerprint, Instant at, int count) {
		for (int index = 0; index < count; index++) {
			pendingRows.computeIfAbsent("metric_samples (project_id, metric, fingerprint, timestamp, duration_ms, value, "
				+ "count, zero_count, min, max)", (table) -> new ArrayList<>()).add("('" + project + "', '" + metric
				+ "', " + fingerprint + ", '" + CLICKHOUSE_TIME.format(at.plusSeconds(index * 3600L))
				+ "', 10000, 1, 1, 0, 1, 1)");
		}
	}

	private void buckets(UUID project, String metric, long fingerprint, Instant at) {
		pendingRows.computeIfAbsent("metric_buckets (project_id, metric, fingerprint, timestamp, idx, count)",
			(table) -> new ArrayList<>()).add("('" + project + "', '" + metric + "', " + fingerprint + ", '"
			+ CLICKHOUSE_TIME.format(at) + "', 5, 2)");
	}

	private void insertPendingRows() throws Exception {
		for (Map.Entry<String, List<String>> table : pendingRows.entrySet()) {
			execute("INSERT INTO " + table.getKey() + " VALUES " + String.join(", ", table.getValue()));
		}
		pendingRows.clear();
	}

	private long count(String table, UUID project, String metric) {
		return clickHouse.queryAll("SELECT count() AS total FROM " + table + " WHERE project_id = '" + project
			+ "' AND metric = '" + metric + "'").getFirst().getLong("total");
	}

	private String base() {
		return "/api/v1/projects/" + projectId + "/metrics";
	}

	private static List<String> names(JsonNode array) {
		List<String> names = new ArrayList<>();
		array.forEach(element -> names.add(element.get("name").asString()));
		return names;
	}

	@Test
	void listsOnlyOldMetricsNoDashboardUses() throws Exception {
		Reply reply = owner.client().get(base() + "/unused");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(names(reply.body())).containsExactly("old_unused");
		JsonNode metric = reply.body().get(0);
		assertThat(metric.get("kind").asString()).isEqualTo("counter");
		assertThat(metric.get("points").asLong()).isEqualTo(5);
		assertThat(Instant.parse(metric.get("lastSeen").asString())).isEqualTo(oldTime);
	}

	@Test
	void countsPointsOfMetricsWhoseRawDataExpired() throws Exception {
		execute("ALTER TABLE metric_samples DELETE WHERE project_id = '" + projectId
			+ "' AND metric = 'old_unused' SETTINGS mutations_sync = 2");
		assertThat(count("metric_samples", projectId, "old_unused")).isZero();
		Reply reply = owner.client().get(base() + "/unused");
		assertThat(reply.body().get(0).get("points").asLong()).isEqualTo(5);
		Reply preview = owner.client().post(base() + "/data/preview", "{\"metric\":\"old_unused\"}");
		assertThat(preview.body().get("points").asLong()).isEqualTo(5);
	}

	@Test
	void deletesAMetricFromEveryTable() throws Exception {
		Reply reply = owner.client().deleteWithBody(base(), "{\"names\":[\"old_unused\"]}");
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(204);
		for (String table : ALL_TABLES) {
			assertThat(count(table, projectId, "old_unused")).as(table).isZero();
			assertThat(count(table, otherProjectId, "old_unused")).as(table + " of another project").isPositive();
		}
		assertThat(count("metric_samples", projectId, "old_used")).isPositive();
		Long audited = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'metric.deleted' "
			+ "AND project_id = ? AND target_id = 'old_unused'", Long.class, projectId);
		assertThat(audited).isEqualTo(1);
	}

	@Test
	void refusesToDeleteAMetricInUseOrRecentOrUnknown() throws Exception {
		for (String name : List.of("old_used", "fresh")) {
			Reply reply = owner.client().deleteWithBody(base(), "{\"names\":[\"old_unused\",\"" + name + "\"]}");
			assertThat(reply.status()).isEqualTo(409);
			assertThat(reply.body().get("code").asString()).isEqualTo("metric_not_unused");
		}
		Reply unknown = owner.client().deleteWithBody(base(), "{\"names\":[\"nope\"]}");
		assertThat(unknown.status()).isEqualTo(404);
		assertThat(unknown.body().get("code").asString()).isEqualTo("metric_not_found");
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
		assertThat(owner.client().deleteWithBody(base(), "{\"names\":[]}").status()).isEqualTo(400);
	}

	@Test
	void previewsAndDeletesPointsInARangeForMatchingSeries() throws Exception {
		Instant cutoff = oldTime.truncatedTo(ChronoUnit.DAYS).minus(12, ChronoUnit.HOURS);
		String selection = "{\"metric\":\"old_unused\",\"from\":\"" + cutoff + "\",\"labels\":{\"host\":\"a\"}}";
		Reply preview = owner.client().post(base() + "/data/preview", selection);
		assertThat(preview.status()).as(String.valueOf(preview.body())).isEqualTo(200);
		assertThat(preview.body().get("points").asLong()).isEqualTo(3);
		Reply allTime = owner.client().post(base() + "/data/preview", "{\"metric\":\"old_unused\"}");
		assertThat(allTime.body().get("points").asLong()).isEqualTo(5);

		Reply deleted = owner.client().deleteWithBody(base() + "/data", selection);
		assertThat(deleted.status()).as(String.valueOf(deleted.body())).isEqualTo(204);
		assertThat(clickHouse.queryAll("SELECT count() AS total FROM metric_samples WHERE project_id = '" + projectId
			+ "' AND metric = 'old_unused' AND fingerprint = 1").getFirst().getLong("total")).isZero();
		assertThat(clickHouse.queryAll("SELECT count() AS total FROM metric_samples WHERE project_id = '" + projectId
			+ "' AND metric = 'old_unused' AND fingerprint = 2").getFirst().getLong("total")).isEqualTo(2);
		assertThat(count("metric_buckets", projectId, "old_unused")).isZero();
		assertThat(count("metric_samples_1d", projectId, "old_unused")).isEqualTo(1);
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
		assertThat(count("metric_samples", otherProjectId, "old_unused")).isEqualTo(5);
		Long audited = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'metric.data_deleted' "
			+ "AND project_id = ?", Long.class, projectId);
		assertThat(audited).isEqualTo(1);

		Reply everything = owner.client().deleteWithBody(base() + "/data", "{\"metric\":\"old_unused\"}");
		assertThat(everything.status()).isEqualTo(204);
		for (String table : POINT_TABLES) {
			assertThat(count(table, projectId, "old_unused")).as(table).isZero();
		}
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
	}

	@Test
	void rejectsABadSelection() throws Exception {
		assertThat(owner.client().post(base() + "/data/preview", "{\"metric\":\"nope\"}").status()).isEqualTo(404);
		assertThat(owner.client().post(base() + "/data/preview", "{\"metric\":\"fresh\",\"from\":\"" + recent + "\",\"to\":\""
			+ recent + "\"}").status()).isEqualTo(400);
		assertThat(owner.client().post(base() + "/data/preview", "{\"metric\":\"fresh\",\"labels\":{\"bad key\":\"x\"}}")
			.status()).isEqualTo(400);
	}

	@Test
	void requiresProjectAdmin() throws Exception {
		assertThat(editor.client().get(base() + "/unused").status()).isEqualTo(403);
		assertThat(editor.client().deleteWithBody(base(), "{\"names\":[\"old_unused\"]}").status()).isEqualTo(403);
		assertThat(editor.client().post(base() + "/data/preview", "{\"metric\":\"fresh\"}").status()).isEqualTo(403);
		assertThat(editor.client().deleteWithBody(base() + "/data", "{\"metric\":\"fresh\"}").status()).isEqualTo(403);
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
	}

	@Test
	void hidesTheProjectFromOutsiders() throws Exception {
		assertThat(outsider.client().get(base() + "/unused").status()).isEqualTo(404);
		assertThat(outsider.client().deleteWithBody(base(), "{\"names\":[\"old_unused\"]}").status()).isEqualTo(404);
		assertThat(outsider.client().post(base() + "/data/preview", "{\"metric\":\"fresh\"}").status()).isEqualTo(404);
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
	}

	@Test
	void anotherProjectsMetricsAreNeverTouched() throws Exception {
		Reply reply = owner.client().deleteWithBody("/api/v1/projects/" + otherProjectId + "/metrics",
			"{\"names\":[\"old_unused\"]}");
		assertThat(reply.status()).isEqualTo(204);
		assertThat(count("metric_series", otherProjectId, "old_unused")).isZero();
		assertThat(count("metric_series", projectId, "old_unused")).isEqualTo(2);
		assertThat(count("metric_samples", projectId, "old_unused")).isEqualTo(5);
	}
}
