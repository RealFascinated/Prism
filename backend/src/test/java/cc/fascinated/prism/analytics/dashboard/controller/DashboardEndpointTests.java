package cc.fascinated.prism.analytics.dashboard.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.DashboardFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DashboardEndpointTests extends IntegrationTestBase {

	private static final String PANEL = "{\"id\":\"p1\",\"title\":\"Orders\",\"type\":\"timeseries\","
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"order\",\"aggregation\":\"count\","
		+ "\"filters\":[{\"property\":\"region\",\"op\":\"in\",\"value\":\"${region}\"}]}}";
	private static final String VARIABLES = "[{\"name\":\"region\",\"label\":\"Region\",\"property\":\"region\"}]";
	private static final String PANELS = "[" + PANEL + "]";
	private static final String DEFINITION = DashboardFixtures.definition(VARIABLES, PANELS);

	private Account owner;
	private Account editor;
	private Account viewer;
	private Account outsider;
	private UUID orgId;
	private UUID projectId;
	private String path;

	@BeforeEach
	void seed() throws Exception {
		DashboardFixtures.Seed seed = DashboardFixtures.seed(accounts(), jdbcTemplate);
		owner = seed.owner();
		editor = seed.editor();
		viewer = seed.viewer();
		outsider = seed.outsider();
		orgId = seed.orgId();
		projectId = seed.projectId();
		path = seed.path();
	}

	@Test
	void createReadUpdateAndDelete() throws Exception {
		Reply created = editor.client().post(path, DashboardFixtures.body("Overview", DEFINITION));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("name").asString()).isEqualTo("Overview");
		assertThat(created.body().get("version").asInt()).isEqualTo(1);
		assertThat(created.body().get("definition").get("panels").get(0).get("id").asString()).isEqualTo("p1");
		String id = created.body().get("id").asString();

		Reply read = viewer.client().get(path + "/" + id);
		assertThat(read.status()).isEqualTo(200);
		assertThat(read.body().get("definition")).isEqualTo(created.body().get("definition"));
		assertThat(read.body().get("starred").asBoolean()).isFalse();

		String changed = DEFINITION.replace("\"refresh\":\"1m\"", "\"refresh\":\"5m\"");
		Reply updated = editor.client().put(path + "/" + id, DashboardFixtures.update("Overview 2", changed, 1));
		assertThat(updated.status()).as(String.valueOf(updated.body())).isEqualTo(200);
		assertThat(updated.body().get("version").asInt()).isEqualTo(2);
		assertThat(updated.body().get("name").asString()).isEqualTo("Overview 2");

		Reply list = viewer.client().get(path);
		assertThat(list.body()).hasSize(1);
		assertThat(list.body().get(0).get("name").asString()).isEqualTo("Overview 2");

		assertThat(editor.client().delete(path + "/" + id).status()).isEqualTo(204);
		assertProblem(viewer.client().get(path + "/" + id), 404, "dashboard_not_found");
		assertThat(viewer.client().get(path).body()).isEmpty();
		assertProblem(editor.client().delete(path + "/" + id), 404, "dashboard_not_found");
	}

	@Test
	void permissionsFollowTheProjectRole() throws Exception {
		String id = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		assertProblem(viewer.client().post(path, DashboardFixtures.body("Other", DEFINITION)), 403, "forbidden");
		assertProblem(viewer.client().put(path + "/" + id, DashboardFixtures.update("Overview", DEFINITION, 1)), 403, "forbidden");
		assertProblem(viewer.client().delete(path + "/" + id), 403, "forbidden");
		assertThat(viewer.client().get(path).status()).isEqualTo(200);
		assertThat(editor.client().post(path, DashboardFixtures.body("Editor made", DEFINITION)).status()).isEqualTo(201);
		assertProblem(outsider.client().get(path), 404, "project_not_found");
		assertProblem(outsider.client().post(path, DashboardFixtures.body("Other", DEFINITION)), 404, "project_not_found");
		assertProblem(outsider.client().get(path + "/" + id), 404, "project_not_found");
	}

	@Test
	void anotherProjectsDashboardIsNotFound() throws Exception {
		String id = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		Reply other = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"App\",\"slug\":\"app\"}");
		String otherPath = "/api/v1/projects/" + other.body().get("id").asString() + "/dashboards";
		assertProblem(owner.client().get(otherPath + "/" + id), 404, "dashboard_not_found");
		assertProblem(owner.client().put(otherPath + "/" + id, DashboardFixtures.update("Overview", DEFINITION, 1)), 404,
			"dashboard_not_found");
		assertProblem(owner.client().delete(otherPath + "/" + id), 404, "dashboard_not_found");
	}

	@Test
	void staleVersionsAreRejected() throws Exception {
		String id = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		assertThat(owner.client().put(path + "/" + id, DashboardFixtures.update("Overview", DEFINITION, 1)).status()).isEqualTo(200);
		assertProblem(editor.client().put(path + "/" + id, DashboardFixtures.update("Stale", DEFINITION, 1)), 409, "version_conflict");
		assertProblem(editor.client().put(path + "/" + id, DashboardFixtures.update("Future", DEFINITION, 7)), 409, "version_conflict");
		assertThat(owner.client().get(path + "/" + id).body().get("name").asString()).isEqualTo("Overview");
		assertThat(editor.client().put(path + "/" + id, DashboardFixtures.update("Fresh", DEFINITION, 2)).status()).isEqualTo(200);
	}

	@Test
	void namesAreUniquePerProject() throws Exception {
		String first = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		DashboardFixtures.create(owner, path, "Revenue", DEFINITION);
		assertProblem(owner.client().post(path, DashboardFixtures.body("Overview", DEFINITION)), 409, "name_taken");
		assertProblem(owner.client().put(path + "/" + first, DashboardFixtures.update("Revenue", DEFINITION, 1)), 409, "name_taken");
		assertThat(owner.client().put(path + "/" + first, DashboardFixtures.update("Overview", DEFINITION, 1)).status()).isEqualTo(200);
		Reply other = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"App\",\"slug\":\"app\"}");
		assertThat(owner.client().post("/api/v1/projects/" + other.body().get("id").asString() + "/dashboards",
			DashboardFixtures.body("Overview", DEFINITION)).status()).isEqualTo(201);
	}

	@Test
	void invalidPanelQueriesAreRejectedOnCreateAndUpdate() throws Exception {
		String badGrid = PANEL.replace("\"w\":12", "\"w\":30");
		String twoPanels = DEFINITION.replace(PANEL, PANEL + "," + badGrid.replace("\"p1\"", "\"p2\""));
		Reply schemaViolation = owner.client().post(path, DashboardFixtures.body("Bad", twoPanels));
		assertProblem(schemaViolation, 400, "invalid_dashboard");
		assertThat(schemaViolation.body().get("detail").asString()).contains("panels[1]");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM dashboards WHERE project_id = ?", Integer.class,
			projectId)).isZero();

		String badQuery = DEFINITION.replace("\"aggregation\":\"count\"", "\"aggregation\":\"median\"");
		Reply created = owner.client().post(path, DashboardFixtures.body("Bad", badQuery));
		assertProblem(created, 400, "invalid_dashboard");
		assertThat(created.body().get("detail").asString()).contains("panels[0].query").contains("aggregation");
		String id = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		Reply updated = owner.client().put(path + "/" + id, DashboardFixtures.update("Overview", badQuery, 1));
		assertProblem(updated, 400, "invalid_dashboard");
		assertThat(owner.client().get(path + "/" + id).body().get("version").asInt()).isEqualTo(1);
	}

	@Test
	void starsAreKeptPerUser() throws Exception {
		String id = DashboardFixtures.create(owner, path, "Overview", DEFINITION);
		String starPath = path + "/" + id + "/star";
		assertThat(viewer.client().put(starPath, null).status()).isEqualTo(204);
		assertThat(viewer.client().get(path).body().get(0).get("starred").asBoolean()).isTrue();
		assertThat(viewer.client().get(path + "/" + id).body().get("starred").asBoolean()).isTrue();
		assertThat(owner.client().get(path).body().get(0).get("starred").asBoolean()).isFalse();
		assertThat(editor.client().get(path + "/" + id).body().get("starred").asBoolean()).isFalse();

		assertThat(viewer.client().delete(starPath).status()).isEqualTo(204);
		assertThat(viewer.client().get(path).body().get(0).get("starred").asBoolean()).isFalse();

		assertThat(owner.client().put(starPath, null).status()).isEqualTo(204);
		Reply updated = owner.client().put(path + "/" + id, DashboardFixtures.update("Overview", DEFINITION, 1));
		assertThat(updated.body().get("starred").asBoolean()).isTrue();
	}
}
