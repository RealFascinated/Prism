package cc.fascinated.prism.analytics.dashboard.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class DashboardEndpointTests extends IntegrationTestBase {

	private static final String PANEL = "{\"id\":\"p1\",\"title\":\"Orders\",\"type\":\"timeseries\","
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"order\",\"aggregation\":\"count\","
		+ "\"filters\":[{\"property\":\"region\",\"op\":\"in\",\"value\":\"${region}\"}]}}";
	private static final String DEFINITION = "{\"schema_version\":14,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
		+ "\"refresh\":\"1m\",\"variables\":[{\"name\":\"region\",\"label\":\"Region\",\"property\":\"region\"}],"
		+ "\"panels\":[" + PANEL + "]}";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;
	private Account owner;
	private Account editor;
	private Account viewer;
	private Account outsider;
	private UUID orgId;
	private UUID projectId;
	private String path;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		editor = accounts.signUp();
		viewer = accounts.signUp();
		outsider = accounts.signUp();
		orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, editor, "MEMBER");
		accounts.addOrgMember(orgId, viewer, "MEMBER");
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(project.body().get("id").asString());
		addProjectMember(editor, "EDITOR");
		addProjectMember(viewer, "VIEWER");
		path = "/api/v1/projects/" + projectId + "/dashboards";
	}

	private void addProjectMember(Account account, String role) {
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, ?)",
			projectId, orgId, account.id(), role);
	}

	private static String body(String name, String definition) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition + "}";
	}

	private static String update(String name, String definition, int version) {
		return "{\"name\":\"" + name + "\",\"definition\":" + definition
			+ ",\"version\":" + version + "}";
	}

	private String create(Account actor, String name) throws Exception {
		Reply reply = actor.client().post(path, body(name, DEFINITION));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(201);
		return reply.body().get("id").asString();
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(status);
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	@Test
	void rowsRoundTripWithTheirCollapsedFlag() throws Exception {
		String row = "{\"id\":\"r1\",\"title\":\"Details\",\"type\":\"row\",\"collapsed\":true,"
			+ "\"grid\":{\"x\":0,\"y\":8,\"w\":24,\"h\":1}}";
		String definition = DEFINITION.replace("\"panels\":[" + PANEL + "]", "\"panels\":[" + PANEL + "," + row + "]");
		Reply created = editor.client().post(path, body("With rows", definition));
		assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
		String id = created.body().get("id").asString();
		Reply read = viewer.client().get(path + "/" + id);
		assertThat(read.body().get("definition").get("panels").get(1).get("type").asString()).isEqualTo("row");
		assertThat(read.body().get("definition").get("panels").get(1).get("collapsed").asBoolean()).isTrue();
		Reply updated = editor.client().put(path + "/" + id, update("With rows", definition.replace("true", "false"), 1));
		assertThat(updated.status()).as(String.valueOf(updated.body())).isEqualTo(200);
		assertThat(updated.body().get("definition").get("panels").get(1).get("collapsed").asBoolean()).isFalse();
		Reply invalid = editor.client().post(path, body("Bad row", definition.replace("\"w\":24", "\"w\":12")));
		assertProblem(invalid, 400, "invalid_dashboard");
		assertThat(invalid.body().get("detail").asString()).contains("panels[1].grid.w");
	}

	@Test
	void pieDashboardsRoundTripAndRejectABadPie() throws Exception {
		String pie = "{\"id\":\"pie1\",\"title\":\"Share\",\"type\":\"pie\","
			+ "\"grid\":{\"x\":0,\"y\":8,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"order\",\"group_by\":[\"region\"],"
			+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"unique_actors\"}]},\"display\":{\"donut\":false,\"legend\":\"right\",\"show_values\":\"percent\","
			+ "\"max_slices\":5}}";
		String definition = DEFINITION.replace("\"panels\":[" + PANEL + "]", "\"panels\":[" + PANEL + "," + pie + "]");
		Reply created = editor.client().post(path, body("With pie", definition));
		assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
		Reply read = viewer.client().get(path + "/" + created.body().get("id").asString());
		assertThat(read.body().get("definition").get("panels").get(1).get("type").asString()).isEqualTo("pie");
		assertThat(read.body().get("definition").get("panels").get(1).get("display").get("max_slices").asInt()).isEqualTo(5);
		Reply invalid = editor.client().post(path, body("Bad pie", definition.replace("\"group_by\":[\"region\"]",
			"\"group_by\":[]")));
		assertProblem(invalid, 400, "invalid_dashboard");
		assertThat(invalid.body().get("detail").asString()).contains("panels[1].query.group_by");
	}

	@Test
	void createReadUpdateAndDelete() throws Exception {
		Reply created = editor.client().post(path, body("Overview", DEFINITION));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("name").asString()).isEqualTo("Overview");
		assertThat(created.body().get("version").asInt()).isEqualTo(1);
		assertThat(created.body().get("definition").get("panels").get(0).get("id").asString()).isEqualTo("p1");
		String id = created.body().get("id").asString();
		assertThat(jdbcTemplate.queryForObject("SELECT jsonb_typeof(definition) FROM dashboards WHERE id = ?::uuid",
			String.class, id)).isEqualTo("object");

		Reply read = viewer.client().get(path + "/" + id);
		assertThat(read.status()).isEqualTo(200);
		assertThat(read.body().get("definition")).isEqualTo(created.body().get("definition"));
		assertThat(read.body().get("starred").asBoolean()).isFalse();

		String changed = DEFINITION.replace("\"refresh\":\"1m\"", "\"refresh\":\"5m\"");
		Reply updated = editor.client().put(path + "/" + id, update("Overview 2", changed, 1));
		assertThat(updated.status()).as(String.valueOf(updated.body())).isEqualTo(200);
		assertThat(updated.body().get("version").asInt()).isEqualTo(2);
		assertThat(updated.body().get("name").asString()).isEqualTo("Overview 2");
		assertThat(updated.body().get("definition").get("refresh").asString()).isEqualTo("5m");

		Reply list = viewer.client().get(path);
		assertThat(list.body()).hasSize(1);
		assertThat(list.body().get(0).get("name").asString()).isEqualTo("Overview 2");
		assertThat(list.body().get(0).has("definition")).isFalse();
		assertThat(list.body().get(0).get("updatedAt").isString()).isTrue();

		assertThat(editor.client().delete(path + "/" + id).status()).isEqualTo(204);
		assertProblem(viewer.client().get(path + "/" + id), 404, "dashboard_not_found");
		assertThat(viewer.client().get(path).body()).isEmpty();
		assertProblem(editor.client().delete(path + "/" + id), 404, "dashboard_not_found");
	}

	@Test
	void permissionsFollowTheProjectRole() throws Exception {
		String id = create(owner, "Overview");
		assertProblem(viewer.client().post(path, body("Other", DEFINITION)), 403, "forbidden");
		assertProblem(viewer.client().put(path + "/" + id, update("Overview", DEFINITION, 1)), 403, "forbidden");
		assertProblem(viewer.client().delete(path + "/" + id), 403, "forbidden");
		assertThat(viewer.client().get(path).status()).isEqualTo(200);
		assertThat(editor.client().post(path, body("Editor made", DEFINITION)).status()).isEqualTo(201);
		assertProblem(outsider.client().get(path), 404, "project_not_found");
		assertProblem(outsider.client().post(path, body("Other", DEFINITION)), 404, "project_not_found");
		assertProblem(outsider.client().get(path + "/" + id), 404, "project_not_found");
	}

	@Test
	void anotherProjectsDashboardIsNotFound() throws Exception {
		String id = create(owner, "Overview");
		Reply other = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"App\",\"slug\":\"app\"}");
		String otherPath = "/api/v1/projects/" + other.body().get("id").asString() + "/dashboards";
		assertProblem(owner.client().get(otherPath + "/" + id), 404, "dashboard_not_found");
		assertProblem(owner.client().put(otherPath + "/" + id, update("Overview", DEFINITION, 1)), 404,
			"dashboard_not_found");
		assertProblem(owner.client().delete(otherPath + "/" + id), 404, "dashboard_not_found");
	}

	@Test
	void archivedProjectsRefuseChangesButStayReadable() throws Exception {
		String id = create(owner, "Overview");
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", null).status()).isEqualTo(200);
		assertProblem(owner.client().post(path, body("New", DEFINITION)), 409, "project_archived");
		assertProblem(owner.client().put(path + "/" + id, update("Overview", DEFINITION, 1)), 409, "project_archived");
		assertProblem(owner.client().delete(path + "/" + id), 409, "project_archived");
		assertThat(viewer.client().get(path + "/" + id).status()).isEqualTo(200);
		assertThat(viewer.client().put(path + "/" + id + "/star", null).status()).isEqualTo(204);
	}

	@Test
	void deletedProjectsAreNotFound() throws Exception {
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = now() WHERE id = ?", projectId);
		assertProblem(owner.client().get(path), 404, "project_not_found");
		assertProblem(owner.client().post(path, body("New", DEFINITION)), 404, "project_not_found");
	}

	@Test
	void staleVersionsAreRejected() throws Exception {
		String id = create(owner, "Overview");
		assertThat(owner.client().put(path + "/" + id, update("Overview", DEFINITION, 1)).status()).isEqualTo(200);
		assertProblem(editor.client().put(path + "/" + id, update("Stale", DEFINITION, 1)), 409, "version_conflict");
		assertProblem(editor.client().put(path + "/" + id, update("Future", DEFINITION, 7)), 409, "version_conflict");
		assertThat(owner.client().get(path + "/" + id).body().get("name").asString()).isEqualTo("Overview");
		assertThat(editor.client().put(path + "/" + id, update("Fresh", DEFINITION, 2)).status()).isEqualTo(200);
	}

	@Test
	void namesAreUniquePerProject() throws Exception {
		String first = create(owner, "Overview");
		create(owner, "Revenue");
		assertProblem(owner.client().post(path, body("Overview", DEFINITION)), 409, "name_taken");
		assertProblem(owner.client().put(path + "/" + first, update("Revenue", DEFINITION, 1)), 409, "name_taken");
		assertThat(owner.client().put(path + "/" + first, update("Overview", DEFINITION, 1)).status()).isEqualTo(200);
		Reply other = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"App\",\"slug\":\"app\"}");
		assertThat(owner.client().post("/api/v1/projects/" + other.body().get("id").asString() + "/dashboards",
			body("Overview", DEFINITION)).status()).isEqualTo(201);
	}

	@Test
	void validatesNameAndRequiredFields() throws Exception {
		assertProblem(owner.client().post(path, body("", DEFINITION)), 400, "validation_failed");
		assertProblem(owner.client().post(path, body("x".repeat(101), DEFINITION)), 400, "validation_failed");
		assertProblem(owner.client().post(path, "{\"name\":\"A\"}"), 400, "validation_failed");
		String id = create(owner, "Overview");
		assertProblem(owner.client().put(path + "/" + id,
			"{\"name\":\"A\",\"definition\":" + DEFINITION + "}"), 400, "validation_failed");
	}

	@Test
	void panelDescriptionsRoundTripAndAreValidated() throws Exception {
		String described = PANEL.replace("\"title\"", "\"description\":\"Orders per day\",\"title\"");
		String definition = DEFINITION.replace(PANEL, described);
		Reply created = editor.client().post(path, body("Described", definition));
		assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
		String id = created.body().get("id").asString();
		Reply read = viewer.client().get(path + "/" + id);
		assertThat(read.body().get("definition").get("panels").get(0).get("description").asString())
			.isEqualTo("Orders per day");
		Reply updated = editor.client().put(path + "/" + id,
			update("Described", definition.replace("Orders per day", "Orders per week"), 1));
		assertThat(updated.body().get("definition").get("panels").get(0).get("description").asString())
			.isEqualTo("Orders per week");
		Reply tooLong = editor.client().post(path,
			body("Long", definition.replace("Orders per day", "a".repeat(301))));
		assertProblem(tooLong, 400, "invalid_dashboard");
		assertThat(tooLong.body().get("detail").asString()).contains("panels[0].description");
		Reply blank = editor.client().post(path, body("Blank", definition.replace("Orders per day", "  ")));
		assertProblem(blank, 400, "invalid_dashboard");
	}

	@Test
	void sharedCrosshairRoundTripsAndMustBeBoolean() throws Exception {
		String definition = DEFINITION.replaceFirst("\\{", "{\"shared_crosshair\":true,");
		Reply created = editor.client().post(path, body("Crosshair", definition));
		assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
		Reply read = viewer.client().get(path + "/" + created.body().get("id").asString());
		assertThat(read.body().get("definition").get("shared_crosshair").asBoolean()).isTrue();
		Reply invalid = editor.client().post(path, body("Bad crosshair", definition.replace("true", "\"yes\"")));
		assertProblem(invalid, 400, "invalid_dashboard");
		assertThat(invalid.body().get("detail").asString()).contains("shared_crosshair");
	}

	@Test
	void schemaViolationsNameThePanel() throws Exception {
		String badGrid = PANEL.replace("\"w\":12", "\"w\":30");
		String definition = DEFINITION.replace(PANEL, PANEL + "," + badGrid.replace("\"p1\"", "\"p2\""));
		Reply reply = owner.client().post(path, body("Bad", definition));
		assertProblem(reply, 400, "invalid_dashboard");
		assertThat(reply.body().get("detail").asString()).contains("panels[1]");
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM dashboards WHERE project_id = ?", Integer.class,
			projectId)).isZero();
	}

	@Test
	void invalidPanelQueriesAreRejectedOnCreateAndUpdate() throws Exception {
		String badQuery = DEFINITION.replace("\"aggregation\":\"count\"", "\"aggregation\":\"median\"");
		Reply created = owner.client().post(path, body("Bad", badQuery));
		assertProblem(created, 400, "invalid_dashboard");
		assertThat(created.body().get("detail").asString()).contains("panels[0].query").contains("aggregation");
		String id = create(owner, "Overview");
		Reply updated = owner.client().put(path + "/" + id, update("Overview", badQuery, 1));
		assertProblem(updated, 400, "invalid_dashboard");
		assertThat(owner.client().get(path + "/" + id).body().get("version").asInt()).isEqualTo(1);
	}

	@Test
	void unknownFilterVariablesAreRejected() throws Exception {
		Reply reply = owner.client().post(path, body("Bad", DEFINITION.replace("${region}", "${country}")));
		assertProblem(reply, 400, "invalid_dashboard");
		assertThat(reply.body().get("detail").asString()).contains("panels[0]").contains("country");
	}

	@Test
	void bodiesOverTheJsonLimitAreRejectedBeforeParsing() throws Exception {
		String padding = "x".repeat(300 * 1024);
		String definition = DEFINITION.replace("\"label\":\"Region\"", "\"label\":\"Region\",\"default\":\"" + padding + "\"");
		assertProblem(owner.client().post(path, body("Big", definition)), 413, "request_too_large");
		assertThat(owner.client().get(path).body()).isEmpty();
	}

	@Test
	void starsAreKeptPerUser() throws Exception {
		String id = create(owner, "Overview");
		String starPath = path + "/" + id + "/star";
		assertThat(viewer.client().put(starPath, null).status()).isEqualTo(204);
		assertThat(viewer.client().put(starPath, null).status()).isEqualTo(204);
		assertThat(viewer.client().get(path).body().get(0).get("starred").asBoolean()).isTrue();
		assertThat(viewer.client().get(path + "/" + id).body().get("starred").asBoolean()).isTrue();
		assertThat(owner.client().get(path).body().get(0).get("starred").asBoolean()).isFalse();
		assertThat(editor.client().get(path + "/" + id).body().get("starred").asBoolean()).isFalse();

		assertThat(viewer.client().delete(starPath).status()).isEqualTo(204);
		assertThat(viewer.client().delete(starPath).status()).isEqualTo(204);
		assertThat(viewer.client().get(path).body().get(0).get("starred").asBoolean()).isFalse();
		assertProblem(outsider.client().put(starPath, null), 404, "project_not_found");
		assertProblem(viewer.client().put(path + "/" + UUID.randomUUID() + "/star", null), 404, "dashboard_not_found");
	}

	@Test
	void updatingKeepsTheStar() throws Exception {
		String id = create(owner, "Overview");
		assertThat(owner.client().put(path + "/" + id + "/star", null).status()).isEqualTo(204);
		Reply updated = owner.client().put(path + "/" + id, update("Overview", DEFINITION, 1));
		assertThat(updated.body().get("starred").asBoolean()).isTrue();
	}

	@Test
	void servesTheDefinitionSchema() throws Exception {
		Reply reply = viewer.client().get("/api/v1/dashboard-schema");
		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("title").asString()).isEqualTo("Dashboard definition");
		assertThat(outsider.client().get("/api/v1/dashboard-schema").status()).isEqualTo(200);
	}

	@Test
	void sessionIsRequired() throws Exception {
		assertThat(new cc.fascinated.prism.support.BrowserClient(port).get(path).status()).isEqualTo(401);
	}

	@Test
	void tablePanelsWithDisplayRoundTrip() throws Exception {
		String table = "{\"id\":\"t1\",\"title\":\"First actions\",\"type\":\"table\","
			+ "\"grid\":{\"x\":0,\"y\":8,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"first-action\","
			+ "\"group_by\":[\"action\"],\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"},"
			+ "{\"key\":\"median\",\"aggregation\":\"p50\",\"property\":\"playtime_active_ms\"}],"
			+ "\"order_by\":{\"by\":\"players\"},\"limit\":15,\"cohort\":{\"event_name\":\"player-quit\","
			+ "\"filters\":[{\"property\":\"server_type\",\"op\":\"eq\",\"value\":\"SURVIVAL\"}]}},"
			+ "\"display\":{\"columns\":{\"median\":{\"label\":\"Median minutes\",\"format\":\"duration_ms\",\"decimals\":1}},\"value_format\":\"humanize\",\"value_labels\":{\"dig\":\"Digging\"}}}";
		String definition = DEFINITION.replace("\"panels\":[" + PANEL + "]", "\"panels\":[" + PANEL + "," + table + "]");
		Reply created = owner.client().post(path, body("Tables", definition));
		assertThat(created.status()).as(String.valueOf(created.body())).isEqualTo(201);
		Reply read = owner.client().get(path + "/" + created.body().get("id").asString());
		assertThat(read.body().get("definition").get("panels").get(1).get("display").get("columns").get("median")
			.get("label").asString()).isEqualTo("Median minutes");
		assertThat(read.body().get("definition").get("panels").get(1).get("query").get("cohort").get("event_name").asString())
			.isEqualTo("player-quit");

		String ghost = definition.replace("\"median\":{\"label\"", "\"ghost\":{\"label\"");
		Reply rejected = owner.client().post(path, body("Ghost", ghost));
		assertProblem(rejected, 400, "invalid_dashboard");
		assertThat(rejected.body().get("detail").asString()).contains("panels[1].display.columns.ghost");
	}
}
