package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InternalProjectEndpointTests extends IntegrationTestBase {

	@Autowired
	private InternalProjectProvisioner provisioner;
	@Autowired
	private InternalMetricsPublisher publisher;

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
		assertThat(count("SELECT count(*) FROM projects WHERE org_id = (SELECT id FROM orgs WHERE system)"))
			.isEqualTo(1);
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = '" + projectId + "'")).isZero();
	}

	@Test
	void theSystemOrgAndItsProjectAreHiddenFromOrdinaryUsers() throws Exception {
		Reply orgs = user.client().get("/api/v1/orgs");
		assertThat(orgs.body().findValuesAsString("slug")).doesNotContain(InternalProjects.ORG_SLUG);

		Reply project = user.client().get("/api/v1/projects/" + projectId);
		assertThat(project.status()).isEqualTo(404);
		assertThat(project.body().get("code").asString()).isEqualTo("project_not_found");
		String orgId = jdbcTemplate.queryForObject("SELECT id FROM orgs WHERE system", String.class);
		assertThat(user.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(admin.client().get("/api/v1/orgs/" + orgId).status()).isEqualTo(404);
		assertThat(admin.client().get("/api/v1/orgs").body().findValuesAsString("slug"))
			.doesNotContain(InternalProjects.ORG_SLUG);
	}

	@Test
	void adminsCanReadTheProjectAndItsMetricsButNotChangeIt() throws Exception {
		Reply project = admin.client().get("/api/v1/projects/" + projectId);
		assertThat(project.status()).isEqualTo(200);
		assertThat(project.body().get("role").asString()).isEqualTo("VIEWER");
		assertThat(admin.client().get(dashboardsPath()).status()).isEqualTo(200);
		assertThat(admin.client().post(dashboardsPath(), "{\"name\":\"Mine\",\"definition\":{}}").status())
			.isEqualTo(403);
		assertThat(count("SELECT count(*) FROM projects WHERE id = '" + projectId + "' AND archived_at IS NULL"))
			.isEqualTo(1);

		publisher.publish();
		String query = "{\"source\":\"metrics\",\"metric\":\"jvm_threads_live\",\"aggregation\":\"latest\","
			+ "\"interval\":\"1h\",\"from\":\"" + Instant.now().minus(2, ChronoUnit.HOURS) + "\",\"to\":\""
			+ Instant.now().plus(1, ChronoUnit.HOURS) + "\"}";
		assertThat(admin.client().post("/api/v1/projects/" + projectId + "/query", query).status()).isEqualTo(200);
		assertThat(user.client().post("/api/v1/projects/" + projectId + "/query", query).status()).isEqualTo(404);
	}

	@Test
	void theMetricsEndpointReturnsTheProjectAndTheCodeDefinedDashboard() throws Exception {
		Reply forbidden = user.client().get("/api/v1/admin/metrics");
		assertThat(forbidden.status()).isEqualTo(403);

		Reply reply = admin.client().get("/api/v1/admin/metrics");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("projectId").asString()).isEqualTo(projectId.toString());
		assertThat(reply.body().get("definition").get("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = '" + projectId + "'")).isZero();
	}
}
