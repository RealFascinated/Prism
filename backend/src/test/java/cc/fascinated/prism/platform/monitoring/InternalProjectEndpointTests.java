package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.MetricFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InternalProjectEndpointTests extends IntegrationTestBase {

	@Autowired
	private InternalProjectProvisioner provisioner;
	@Autowired
	private InternalMetricsPublisher publisher;
	@Autowired
	private Client clickHouse;

	private Account admin;
	private Account user;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		provisioner.provision();
		admin = accounts().signUpAdmin();
		user = accounts().signUp();
		projectId = jdbcTemplate.queryForObject("SELECT p.id FROM projects p JOIN orgs o ON o.id = p.org_id WHERE o.system",
			UUID.class);
	}

	private int count(String sql) {
		return jdbcTemplate.queryForObject(sql, Integer.class);
	}

	private String dashboardsPath() {
		return "/api/v1/projects/" + projectId + "/dashboards";
	}

	@Test
	void provisioningIsIdempotentAndStoresNoDashboard() {
		provisioner.provision();
		provisioner.provision();

		assertThat(count("SELECT count(*) FROM orgs WHERE system")).isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT slug FROM orgs WHERE system", String.class))
			.isEqualTo(InternalProjects.ORG_SLUG);
		assertThat(count("SELECT count(*) FROM projects WHERE org_id = (SELECT id FROM orgs WHERE system)"))
			.isEqualTo(1);
		assertThat(jdbcTemplate.queryForObject("SELECT retention_days FROM projects WHERE id = ?", Integer.class,
			projectId)).isEqualTo(30);
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = '" + projectId + "'")).isZero();
	}

	@Test
	void theSystemOrgAndItsProjectAreHiddenFromOrdinaryUsers() throws Exception {
		Reply orgs = user.client().get("/api/v1/orgs");
		assertThat(orgs.body().findValuesAsString("slug")).doesNotContain(InternalProjects.ORG_SLUG);

		Reply project = user.client().get("/api/v1/projects/" + projectId);
		assertThat(project.status()).isEqualTo(404);
		assertThat(project.body().get("code").asString()).isEqualTo("project_not_found");
		assertThat(user.client().get(dashboardsPath()).status()).isEqualTo(404);
		assertThat(user.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").status()).isEqualTo(404);
		String orgId = jdbcTemplate.queryForObject("SELECT id FROM orgs WHERE system", String.class);
		assertThat(user.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(admin.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(admin.client().get("/api/v1/orgs").body().findValuesAsString("slug"))
			.doesNotContain(InternalProjects.ORG_SLUG);
	}

	@Test
	void theReservedSlugCannotBeTakenByAnOrdinaryOrg() throws Exception {
		Reply reply = user.client().post("/api/v1/orgs", "{\"name\":\"Mine\",\"slug\":\"" + InternalProjects.ORG_SLUG + "\"}");
		assertThat(reply.status()).isEqualTo(409);
		assertThat(reply.body().get("code").asString()).isEqualTo("slug_taken");
	}

	@Test
	void adminsCanReadTheProjectButNotChangeIt() throws Exception {
		Reply project = admin.client().get("/api/v1/projects/" + projectId);
		assertThat(project.status()).isEqualTo(200);
		assertThat(project.body().get("role").asString()).isEqualTo("VIEWER");
		assertThat(admin.client().get(dashboardsPath()).status()).isEqualTo(200);
		assertThat(admin.client().get("/api/v1/projects/" + projectId + "/overview-dashboard").status()).isEqualTo(200);
		assertThat(admin.client().post(dashboardsPath(), "{\"name\":\"Mine\",\"definition\":{}}").status())
			.isEqualTo(403);
		assertThat(admin.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(403);
		assertThat(admin.client().delete("/api/v1/projects/" + projectId).status()).isEqualTo(403);
		assertThat(admin.client().post("/api/v1/projects/" + projectId + "/members",
			"{\"userId\":\"" + user.id() + "\",\"role\":\"VIEWER\"}").status()).isEqualTo(403);
		assertThat(count("SELECT count(*) FROM projects WHERE id = '" + projectId + "' AND archived_at IS NULL"))
			.isEqualTo(1);
	}

	@Test
	void theMetricsEndpointReturnsTheProjectAndTheCodeDefinedDashboard() throws Exception {
		Reply forbidden = user.client().get("/api/v1/admin/metrics");
		assertThat(forbidden.status()).isEqualTo(403);

		Reply reply = admin.client().get("/api/v1/admin/metrics");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("projectId").asString()).isEqualTo(projectId.toString());
		assertThat(reply.body().get("projectSlug").asString()).isEqualTo(InternalProjects.PROJECT_SLUG);
		assertThat(reply.body().get("definition").get("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(reply.body().get("definition").get("panels").size()).isGreaterThan(20);
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = '" + projectId + "'")).isZero();
	}

	@Test
	void thePublisherStoresMeterSnapshotsInTheInternalProjectAsMetrics() throws Exception {
		new IngestClient(port).post("not-a-key", MetricFixtures.batch(List.of()));
		assertThat(admin.client().post("/api/v1/projects/" + projectId + "/query", "{}").status()).isEqualTo(400);
		assertThat(admin.client().get("/api/v1/admin/metrics").status()).isEqualTo(200);

		int stored = publisher.publish();

		assertThat(stored).isPositive();
		List<GenericRecord> rows = clickHouse.queryAll("SELECT metric, toString(kind) AS kind FROM metric_series "
			+ "WHERE project_id = '" + projectId + "' GROUP BY metric, kind");
		assertThat(rows).extracting((row) -> row.getString("metric") + ":" + row.getString("kind")).contains(
			"jvm_memory_used:gauge", "jvm_threads_live:gauge", "events_stored:gauge", "storage_disk_bytes:gauge",
			"clickhouse_queries_running:gauge", "postgres_connections_active:gauge", "scheduler_executions_due:gauge",
			"http_server_requests:histogram");
		List<GenericRecord> latency = clickHouse.queryAll("SELECT labels['uri'] AS uri FROM metric_series WHERE project_id = '"
			+ projectId + "' AND metric = 'http_server_requests'");
		assertThat(latency).extracting((row) -> row.getString("uri")).contains("/api/v1/ingest",
			"/api/v1/projects/{projectId}/query");
	}

	@Test
	void onlyAdminsCanQueryTheInternalMetrics() throws Exception {
		publisher.publish();
		String query = "{\"source\":\"metrics\",\"metric\":\"jvm_threads_live\",\"aggregation\":\"latest\","
			+ "\"interval\":\"1h\",\"from\":\"" + Instant.now().minus(2, ChronoUnit.HOURS) + "\",\"to\":\""
			+ Instant.now().plus(1, ChronoUnit.HOURS) + "\"}";

		assertThat(admin.client().post("/api/v1/projects/" + projectId + "/query", query).status()).isEqualTo(200);
		assertThat(user.client().post("/api/v1/projects/" + projectId + "/query", query).status()).isEqualTo(404);
	}
}
