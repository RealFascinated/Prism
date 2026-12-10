package cc.fascinated.prism.platform.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * The dashboard write tools through the real {@code /api/mcp} endpoint, against the real databases.
 */
class McpWriteToolsTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final String TOKEN_NAME = "claude-writer";
	private static final String DEFINITION = "{\"schema_version\":11,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
		+ "\"refresh\":\"1m\",\"variables\":[],\"panels\":["
		+ "{\"id\":\"details\",\"title\":\"Details\",\"type\":\"row\",\"collapsed\":false,"
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":24,\"h\":1}},"
		+ "{\"id\":\"orders\",\"title\":\"Orders\",\"type\":\"timeseries\",\"grid\":{\"x\":0,\"y\":1,\"w\":12,\"h\":8},"
		+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"auto\"}},"
		+ "{\"id\":\"total\",\"title\":\"Total\",\"type\":\"stat\",\"grid\":{\"x\":12,\"y\":1,\"w\":6,\"h\":4},"
		+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}]}";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private McpTestClient mcp;
	private Account owner;
	private Account viewer;
	private UUID orgId;
	private UUID projectId;
	private String writeToken;
	private String readToken;
	private String dashboardId;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		mcp = new McpTestClient(port);
		owner = accounts.signUp();
		viewer = accounts.signUp();
		orgId = accounts.createOrg(owner);
		accounts.addOrgMember(orgId, viewer, "MEMBER");
		Reply project = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"web\",\"slug\":\"web\"}");
		assertThat(project.status()).isEqualTo(201);
		projectId = UUID.fromString(project.body().get("id").asString());
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, 'VIEWER')",
			projectId, orgId, viewer.id());
		writeToken = createToken(owner, TOKEN_NAME, "[\"dashboards:write\"]");
		readToken = createToken(owner, "reader", "[\"dashboards:read\"]");
		Reply dashboard = owner.client().post("/api/v1/projects/" + projectId + "/dashboards",
			"{\"name\":\"Shop\",\"definition\":" + DEFINITION + "}");
		assertThat(dashboard.status()).as(String.valueOf(dashboard.body())).isEqualTo(201);
		dashboardId = dashboard.body().get("id").asString();
	}

	private String createToken(Account account, String name, String scopesJson) throws Exception {
		Reply created = account.client().post("/api/v1/user/access-tokens",
			"{\"name\":\"" + name + "\",\"scopes\":" + scopesJson + "}");
		assertThat(created.status()).isEqualTo(201);
		return created.body().get("token").asString();
	}

	private ToolResult call(String token, String tool, Object... arguments) throws Exception {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("project", projectId.toString());
		for (int index = 0; index < arguments.length; index += 2) {
			map.put((String) arguments[index], arguments[index + 1]);
		}
		return mcp.call(token, tool, map);
	}

	private JsonNode ok(ToolResult result) {
		assertThat(result.isError()).as(result.text()).isFalse();
		return result.json();
	}

	private JsonNode failure(ToolResult result, String code) {
		assertThat(result.isError()).as(result.text()).isTrue();
		assertThat(result.json().get("code").asString()).as(result.text()).isEqualTo(code);
		return result.json();
	}

	private static Map<String, Object> op(String name, Object... pairs) {
		Map<String, Object> operation = new LinkedHashMap<>();
		operation.put("op", name);
		for (int index = 0; index < pairs.length; index += 2) {
			operation.put((String) pairs[index], pairs[index + 1]);
		}
		return operation;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> panel(String title, String type, String event) {
		return MAPPER.readValue("{\"title\":\"" + title + "\",\"type\":\"" + type + "\",\"query\":{\"event_name\":\""
			+ event + "\",\"aggregation\":\"count\",\"interval\":\"auto\"}}", Map.class);
	}

	private JsonNode read() throws Exception {
		return ok(call(readToken, "get_dashboard", "dashboard", dashboardId, "includeDefinition", true));
	}

	private int version() throws Exception {
		return read().get("version").asInt();
	}

	private JsonNode edit(Object... operations) throws Exception {
		return ok(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations", List.of(operations),
			"expectedVersion", version()));
	}

	private JsonNode panelOf(String id) throws Exception {
		for (JsonNode panel : read().get("definition").get("panels")) {
			if (id.equals(panel.get("id").asString())) {
				return panel;
			}
		}
		return null;
	}

	private int count(String sql, Object... arguments) {
		return jdbcTemplate.queryForObject(sql, Integer.class, arguments);
	}

	@Test
	void addPanelPlacesItAndReportsTheResult() throws Exception {
		Map<String, Object> noData = panel("Refunds", "timeseries", "refund_that_never_happened");

		JsonNode result = edit(op("add_panel", "panel", noData, "after", "orders"));

		assertThat(result.get("dryRun").asBoolean()).isFalse();
		assertThat(result.get("version").asInt()).isEqualTo(2);
		assertThat(result.get("revision").asInt()).isEqualTo(2);
		assertThat(result.get("path").asString()).startsWith("/org-").endsWith("/web/dashboards/" + dashboardId);
		assertThat(result.get("outline").get("panels")).hasSize(4);
		assertThat(result.get("warnings").toString()).contains("refunds").contains("returned no data");
		JsonNode added = panelOf("refunds");
		assertThat(added.get("grid").get("w").asInt()).isPositive();
		LayoutAssertions.assertGuarantees((ArrayNode) read().get("definition").get("panels"));
	}

	@Test
	void updatePanelAppliesAMergePatchAndNullRemovesAKey() throws Exception {
		edit(op("update_panel", "id", "orders", "changes",
			Map.of("title", "Revenue", "description", "All orders", "query", Map.of("aggregation", "avg",
				"property", "amount"))));
		JsonNode updated = panelOf("orders");
		assertThat(updated.get("title").asString()).isEqualTo("Revenue");
		assertThat(updated.get("description").asString()).isEqualTo("All orders");
		assertThat(updated.get("query").get("aggregation").asString()).isEqualTo("avg");
		assertThat(updated.get("query").get("event_name").asString()).isEqualTo("purchase");

		Map<String, Object> removal = new LinkedHashMap<>();
		removal.put("description", null);
		edit(op("update_panel", "id", "orders", "changes", removal));
		assertThat(panelOf("orders").has("description")).isFalse();
	}

	@Test
	void movePanelByGridAndAfter() throws Exception {
		edit(op("move_panel", "id", "total", "grid", Map.of("x", 0, "y", 20, "w", 8, "h", 5)));
		JsonNode moved = panelOf("total").get("grid");
		assertThat(moved.get("w").asInt()).isEqualTo(8);
		assertThat(moved.get("h").asInt()).isEqualTo(5);

		edit(op("move_panel", "id", "total", "after", "orders"));
		JsonNode afterOrders = panelOf("total").get("grid");
		assertThat(afterOrders.get("y").asInt()).isEqualTo(panelOf("orders").get("grid").get("y").asInt()
			+ panelOf("orders").get("grid").get("h").asInt());
		LayoutAssertions.assertGuarantees((ArrayNode) read().get("definition").get("panels"));
	}

	@Test
	void removePanelDropsItAndClosesTheGap() throws Exception {
		edit(op("remove_panel", "id", "orders"));

		assertThat(panelOf("orders")).isNull();
		assertThat(panelOf("total").get("grid").get("y").asInt()).isEqualTo(1);
	}

	@Test
	void rowsCanBeAddedAndCollapsed() throws Exception {
		edit(op("add_row", "title", "Details 2", "after", "orders"));
		JsonNode row = panelOf("details_2");
		assertThat(row.get("type").asString()).isEqualTo("row");
		assertThat(row.get("collapsed").asBoolean()).isFalse();

		edit(op("set_row_collapsed", "id", "details_2", "collapsed", true));
		assertThat(panelOf("details_2").get("collapsed").asBoolean()).isTrue();
	}

	@Test
	void timeRefreshVariablesAndRenameChangeTheDashboard() throws Exception {
		edit(op("set_time", "from", "now-7d", "to", "now"), op("set_refresh", "refresh", "30s"),
			op("set_variables", "variables", List.of(Map.of("name", "region", "property", "region"))),
			op("rename", "name", "Shop overview"));

		JsonNode dashboard = read();
		assertThat(dashboard.get("name").asString()).isEqualTo("Shop overview");
		assertThat(dashboard.get("time").get("from").asString()).isEqualTo("now-7d");
		assertThat(dashboard.get("refresh").asString()).isEqualTo("30s");
		assertThat(dashboard.get("variables").get(0).get("name").asString()).isEqualTo("region");
	}

	@Test
	void aBatchIsOneRevisionAndOneBadOperationSavesNothing() throws Exception {
		edit(op("add_panel", "panel", panel("One", "stat", "purchase")),
			op("add_panel", "panel", panel("Two", "stat", "purchase")));
		assertThat(count("SELECT count(*) FROM dashboard_revisions WHERE dashboard_id = ?::uuid", dashboardId))
			.isEqualTo(2);

		int versionBefore = version();
		JsonNode error = failure(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("add_panel", "panel", panel("Three", "stat", "purchase")),
				op("move_panel", "id", "missing", "grid", Map.of("x", 0, "y", 0))),
			"expectedVersion", versionBefore), "invalid_dashboard");

		assertThat(error.get("problems").get(0).get("path").asString()).isEqualTo("operations[1]");
		assertThat(error.get("problems").get(0).get("problem").asString()).contains("missing");
		assertThat(error.get("problems").get(0).get("hint").asString()).isNotBlank();
		assertThat(panelOf("three")).isNull();
		assertThat(version()).isEqualTo(versionBefore);
		assertThat(count("SELECT count(*) FROM dashboard_revisions WHERE dashboard_id = ?::uuid", dashboardId))
			.isEqualTo(2);
	}

	@Test
	@SuppressWarnings("unchecked")
	void aResultThatBreaksTheRulesListsEveryProblemAndSavesNothing() throws Exception {
		Map<String, Object> broken = panel("Broken", "timeseries", "purchase");
		((Map<String, Object>) broken.get("query")).put("aggregation", "bogus");
		Map<String, Object> alsoBroken = panel("Also", "stat", "purchase");
		alsoBroken.put("unknown_key", 1);

		JsonNode error = failure(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("add_panel", "panel", broken), op("add_panel", "panel", alsoBroken))), "invalid_dashboard");

		assertThat(error.get("problems").size()).isGreaterThanOrEqualTo(2);
		for (JsonNode problem : error.get("problems")) {
			assertThat(problem.get("path").asString()).startsWith("panels[");
			assertThat(problem.get("problem").asString()).isNotBlank();
			assertThat(problem.get("hint").asString()).contains("get_dashboard_guide topic");
		}
		assertThat(version()).isEqualTo(1);
	}

	@Test
	void dryRunReturnsWhatWouldBeSavedAndPersistsNothing() throws Exception {
		int auditBefore = count("SELECT count(*) FROM audit_events WHERE action LIKE 'dashboard.%'");

		JsonNode result = ok(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("add_panel", "panel", panel("Preview", "stat", "purchase")), op("rename", "name", "Renamed")),
			"expectedVersion", 1, "dryRun", true));

		assertThat(result.get("dryRun").asBoolean()).isTrue();
		assertThat(result.get("version").asInt()).isEqualTo(2);
		assertThat(result.get("revision").asInt()).isEqualTo(2);
		assertThat(result.get("outline").get("name").asString()).isEqualTo("Renamed");
		assertThat(result.get("outline").get("definition").get("panels")).hasSize(4);
		assertThat(read().get("name").asString()).isEqualTo("Shop");
		assertThat(version()).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM dashboard_revisions WHERE dashboard_id = ?::uuid", dashboardId))
			.isEqualTo(1);
		assertThat(count("SELECT count(*) FROM audit_events WHERE action LIKE 'dashboard.%'")).isEqualTo(auditBefore);

		ok(call(writeToken, "create_dashboard", "name", "Ghost", "dryRun", true));
		ok(call(writeToken, "duplicate_dashboard", "dashboard", dashboardId, "name", "Ghost", "dryRun", true));
		ok(call(writeToken, "restore_revision", "dashboard", dashboardId, "revision", 1, "dryRun", true));
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = ?", projectId)).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM audit_events WHERE action LIKE 'dashboard.%'")).isEqualTo(auditBefore);
		failure(call(writeToken, "create_dashboard", "name", "Shop", "dryRun", true), "name_taken");
		failure(call(writeToken, "duplicate_dashboard", "dashboard", dashboardId, "name", "Shop", "dryRun", true),
			"name_taken");
	}

	@Test
	void aStaleExpectedVersionReportsTheCurrentVersion() throws Exception {
		edit(op("rename", "name", "Second"));

		JsonNode error = failure(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "Third")), "expectedVersion", 1), "version_conflict");
		assertThat(error.get("currentVersion").asInt()).isEqualTo(2);
		assertThat(error.get("message").asString()).contains("version 2, not 1");

		failure(call(writeToken, "update_dashboard", "dashboard", dashboardId, "definition",
			MAPPER.readValue(DEFINITION, Map.class), "expectedVersion", 1), "version_conflict");
		assertThat(read().get("name").asString()).isEqualTo("Second");
	}

	@Test
	void updateDashboardReplacesTheDefinition() throws Exception {
		Map<?, ?> definition = MAPPER.readValue(DEFINITION.replace("now-24h", "now-30d"), Map.class);

		JsonNode result = ok(call(writeToken, "update_dashboard", "dashboard", dashboardId, "definition", definition,
			"expectedVersion", 1));

		assertThat(result.get("version").asInt()).isEqualTo(2);
		assertThat(read().get("time").get("from").asString()).isEqualTo("now-30d");
		assertThat(call(writeToken, "update_dashboard", "dashboard", dashboardId, "definition", definition).isError())
			.isTrue();
	}

	@Test
	void aMinimalModelStyleDashboardIsStoredCanonical() throws Exception {
		Map<?, ?> minimal = MAPPER.readValue("{\"schema_version\":11,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"section\",\"title\":\"Section\",\"type\":\"row\","
			+ "\"grid\":{\"x\":0,\"y\":0,\"w\":24,\"h\":1}},"
			+ "{\"id\":\"top\",\"title\":\"Top\",\"type\":\"table\",\"grid\":{\"x\":0,\"y\":1,\"w\":12,\"h\":8},"
			+ "\"query\":{\"event_name\":\"purchase\",\"group_by\":[\"country\"],"
			+ "\"metrics\":[{\"key\":\"orders\",\"aggregation\":\"count\"}]}},"
			+ "{\"id\":\"total\",\"title\":\"Total\",\"type\":\"stat\",\"grid\":{\"x\":12,\"y\":1,\"w\":6,\"h\":4},"
			+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}]}", Map.class);

		JsonNode dryRun = ok(call(writeToken, "create_dashboard", "name", "Canonical", "definition", minimal,
			"dryRun", true));
		JsonNode created = ok(call(writeToken, "create_dashboard", "name", "Canonical", "definition", minimal));

		String id = created.get("outline").get("id").asString();
		String stored = jdbcTemplate.queryForObject("SELECT definition::text FROM dashboards WHERE id = ?::uuid",
			String.class, id);
		JsonNode definition = MAPPER.readTree(stored);
		assertThat(definition.get("refresh").asString()).isEqualTo("off");
		assertThat(definition.get("shared_crosshair").asBoolean()).isFalse();
		JsonNode panels = definition.get("panels");
		assertThat(panels.get(0).get("collapsed").isBoolean()).isTrue();
		assertThat(panels.get(0).get("collapsed").asBoolean()).isFalse();
		assertThat(panels.get(1).get("query").get("source").asString()).isEqualTo("events");
		assertThat(panels.get(1).get("query").get("order_by").toString())
			.isEqualTo("{\"by\":\"orders\",\"direction\":\"desc\"}");
		assertThat(panels.get(1).get("display").get("format").asString()).isEqualTo("number");
		assertThat(panels.get(2).get("display").toString()).isEqualTo("{\"format\":\"number\",\"reduce\":\"last\"}");
		assertThat(dryRun.get("outline").get("definition")).isEqualTo(definition);
	}

	@Test
	void createDashboardUsesTheStarterOrAGivenDefinition() throws Exception {
		JsonNode starter = ok(call(writeToken, "create_dashboard", "name", "Fresh"));
		assertThat(starter.get("version").asInt()).isEqualTo(1);
		assertThat(starter.get("revision").asInt()).isEqualTo(1);
		assertThat(starter.get("outline").get("panels")).hasSize(1);
		assertThat(starter.get("path").asString()).endsWith("/dashboards/" + starter.get("outline").get("id").asString());

		JsonNode custom = ok(call(writeToken, "create_dashboard", "name", "Custom", "definition",
			MAPPER.readValue(DEFINITION, Map.class)));
		assertThat(custom.get("outline").get("panels")).hasSize(3);

		failure(call(writeToken, "create_dashboard", "name", "Fresh"), "name_taken");
		failure(call(writeToken, "create_dashboard", "name", "  "), "invalid_argument");
		JsonNode invalid = failure(call(writeToken, "create_dashboard", "name", "Bad", "definition",
			Map.of("schema_version", 6)), "invalid_dashboard");
		assertThat(invalid.get("problems")).isNotEmpty();
	}

	@Test
	void restoreRevisionBringsBackOldContentAsANewRevision() throws Exception {
		edit(op("remove_panel", "id", "orders"));
		assertThat(panelOf("orders")).isNull();

		JsonNode result = ok(call(writeToken, "restore_revision", "dashboard", dashboardId, "revision", 1));

		assertThat(result.get("version").asInt()).isEqualTo(3);
		assertThat(result.get("revision").asInt()).isEqualTo(3);
		assertThat(panelOf("orders")).isNotNull();
		assertThat(jdbcTemplate.queryForObject("SELECT restored_from_number FROM dashboard_revisions "
			+ "WHERE dashboard_id = ?::uuid AND revision_number = 3", Integer.class, dashboardId)).isEqualTo(1);
		failure(call(writeToken, "restore_revision", "dashboard", dashboardId, "revision", 99), "revision_not_found");
	}

	@Test
	void duplicateDashboardCopiesTheDefinitionUnderANewName() throws Exception {
		JsonNode result = ok(call(writeToken, "duplicate_dashboard", "dashboard", dashboardId, "name", "Shop copy"));

		assertThat(result.get("outline").get("name").asString()).isEqualTo("Shop copy");
		assertThat(result.get("outline").get("panels")).hasSize(3);
		assertThat(result.get("outline").get("id").asString()).isNotEqualTo(dashboardId);
		failure(call(writeToken, "duplicate_dashboard", "dashboard", dashboardId, "name", "Shop copy"), "name_taken");
	}

	@Test
	void writesRecordTheSourceAndTheAudit() throws Exception {
		edit(op("rename", "name", "Via mcp"));
		ok(call(writeToken, "restore_revision", "dashboard", dashboardId, "revision", 1));
		JsonNode created = ok(call(writeToken, "create_dashboard", "name", "New"));
		assertThat(created.get("revision").asInt()).isEqualTo(1);

		assertThat(jdbcTemplate.queryForList("SELECT source FROM dashboard_revisions WHERE dashboard_id = ?::uuid "
			+ "ORDER BY revision_number", String.class, dashboardId)).containsExactly(null, TOKEN_NAME, TOKEN_NAME);
		for (String action : List.of("dashboard.updated", "dashboard.restored", "dashboard.created")) {
			List<Map<String, Object>> entries = jdbcTemplate.queryForList(
				"SELECT detail::text AS detail FROM audit_events WHERE action = ? AND actor_user_id = ? "
					+ "AND detail ->> 'via' IS NOT NULL", action, owner.id());
			assertThat(entries).as(action).hasSize(1);
			JsonNode detail = MAPPER.readTree((String) entries.get(0).get("detail"));
			assertThat(detail.get("via").asString()).isEqualTo("mcp");
			assertThat(detail.get("token").asString()).isEqualTo(TOKEN_NAME);
		}
	}

	@Test
	void anUpdateFromTheAppIsAuditedWithoutAnOriginAndHasNoSource() throws Exception {
		Reply saved = owner.client().put("/api/v1/projects/" + projectId + "/dashboards/" + dashboardId,
			"{\"name\":\"From app\",\"version\":1,\"definition\":" + DEFINITION + "}");
		assertThat(saved.status()).isEqualTo(200);

		assertThat(jdbcTemplate.queryForObject("SELECT detail::text FROM audit_events WHERE action = 'dashboard.updated' "
			+ "AND target_id = ?", String.class, dashboardId)).doesNotContain("via");
		ok(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "From mcp"))));
		Reply revisions = owner.client().get("/api/v1/projects/" + projectId + "/dashboards/" + dashboardId
			+ "/revisions");
		assertThat(revisions.body().get("revisions").get(0).get("source").asString()).isEqualTo(TOKEN_NAME);
		assertThat(revisions.body().get("revisions").get(1).has("source")
			&& !revisions.body().get("revisions").get(1).get("source").isNull()).isFalse();
		Reply revision = owner.client().get("/api/v1/projects/" + projectId + "/dashboards/" + dashboardId
			+ "/revisions/3");
		assertThat(revision.body().get("source").asString()).isEqualTo(TOKEN_NAME);
	}

	@Test
	void aViewerCannotWriteEvenWithAWriteToken() throws Exception {
		String viewerToken = createToken(viewer, "viewer-token", "[\"dashboards:write\"]");

		assertThat(ok(call(viewerToken, "get_dashboard", "dashboard", dashboardId)).get("name").asString())
			.isEqualTo("Shop");
		failure(call(viewerToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "Hacked"))), "forbidden");
		failure(call(viewerToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "Hacked")), "dryRun", true), "forbidden");
		failure(call(viewerToken, "create_dashboard", "name", "Nope"), "forbidden");
		failure(call(viewerToken, "duplicate_dashboard", "dashboard", dashboardId, "name", "Nope"), "forbidden");
		failure(call(viewerToken, "restore_revision", "dashboard", dashboardId, "revision", 1), "forbidden");
		assertThat(read().get("name").asString()).isEqualTo("Shop");
	}

	@Test
	void aReadOnlyTokenCannotWriteAndDoesNotSeeTheWriteTools() throws Exception {
		List<String> writeTools = List.of("create_dashboard", "edit_dashboard", "update_dashboard",
			"restore_revision", "duplicate_dashboard");

		assertThat(mcp.listToolNames(readToken)).doesNotContainAnyElementsOf(writeTools);
		assertThat(mcp.listToolNames(writeToken)).containsAll(writeTools).contains("get_dashboard");
		failure(call(readToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "Nope"))), "insufficient_scope");
		failure(call(readToken, "create_dashboard", "name", "Nope"), "insufficient_scope");
	}

	@Test
	void anArchivedProjectRejectsWrites() throws Exception {
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(200);

		failure(call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations",
			List.of(op("rename", "name", "Nope"))), "project_archived");
		failure(call(writeToken, "create_dashboard", "name", "Nope", "dryRun", true), "project_archived");
		failure(call(writeToken, "restore_revision", "dashboard", dashboardId, "revision", 1), "project_archived");
		assertThat(ok(call(readToken, "get_dashboard", "dashboard", dashboardId)).get("name").asString())
			.isEqualTo("Shop");
	}

	@Test
	void noToolDeletesADashboard() throws Exception {
		for (String token : List.of(writeToken, readToken)) {
			assertThat(mcp.listToolNames(token)).noneMatch((name) -> name.contains("delete"));
		}
		assertThat(call(writeToken, "delete_dashboard", "dashboard", dashboardId).isError()).isTrue();
		assertThat(count("SELECT count(*) FROM dashboards WHERE project_id = ?", projectId)).isEqualTo(1);
	}

	@Test
	void everyToolErrorCarriesItsStableCode() throws Exception {
		failure(call(readToken, "get_dashboard", "dashboard", UUID.randomUUID().toString()), "dashboard_not_found");
		failure(call(readToken, "get_dashboard", "dashboard", "not-an-id"), "invalid_argument");
		JsonNode error = failure(call(writeToken, "edit_dashboard", "dashboard", UUID.randomUUID().toString(),
			"operations", List.of(op("rename", "name", "x"))), "dashboard_not_found");
		assertThat(error.get("message").asString()).isEqualTo("Dashboard not found");
	}

	@Test
	void layoutStaysValidAfterRandomBatches() throws Exception {
		Random random = new Random(20260611L);
		List<String> types = List.of("timeseries", "bar", "stat", "table");
		int created = 0;
		for (int batch = 0; batch < 25; batch++) {
			List<String> ids = new ArrayList<>();
			List<String> rows = new ArrayList<>();
			for (JsonNode existing : read().get("definition").get("panels")) {
				ids.add(existing.get("id").asString());
				if ("row".equals(existing.get("type").asString())) {
					rows.add(existing.get("id").asString());
				}
			}
			List<Map<String, Object>> operations = new ArrayList<>();
			int size = 1 + random.nextInt(4);
			for (int step = 0; step < size; step++) {
				int choice = random.nextInt(7);
				String target = ids.isEmpty() ? null : ids.get(random.nextInt(ids.size()));
				if (choice <= 1 || target == null) {
					String id = "gen_" + created++;
					Map<String, Object> panel = panel("Generated " + id, types.get(random.nextInt(types.size())),
						"purchase");
					panel.put("id", id);
					if (random.nextBoolean()) {
						panel.put("grid", Map.of("x", random.nextInt(30), "y", random.nextInt(40), "w",
							1 + random.nextInt(30), "h", 1 + random.nextInt(12)));
					}
					operations.add(op("add_panel", "panel", panel, "after", random.nextBoolean() ? target : null));
					ids.add(id);
				} else if (choice == 2) {
					operations.add(op("move_panel", "id", target, "grid", Map.of("x", random.nextInt(30), "y",
						random.nextInt(50))));
				} else if (choice == 3) {
					String after = ids.get(random.nextInt(ids.size()));
					if (!after.equals(target)) {
						operations.add(op("move_panel", "id", target, "after", after));
					}
				} else if (choice == 4) {
					operations.add(op("remove_panel", "id", target));
					ids.remove(target);
					rows.remove(target);
				} else if (choice == 5) {
					String id = "row_" + created++;
					operations.add(op("add_row", "title", "Section " + id, "id", id, "after",
						random.nextBoolean() ? target : null));
					ids.add(id);
					rows.add(id);
				} else if (!rows.isEmpty()) {
					operations.add(op("set_row_collapsed", "id", rows.get(random.nextInt(rows.size())), "collapsed",
						random.nextBoolean()));
				}
			}
			if (operations.isEmpty()) {
				continue;
			}
			ToolResult result = call(writeToken, "edit_dashboard", "dashboard", dashboardId, "operations", operations,
				"expectedVersion", version());
			if (result.isError() && result.text().contains("is already used")) {
				continue;
			}
			ok(result);
			LayoutAssertions.assertGuarantees((ArrayNode) read().get("definition").get("panels"));
		}
	}
}
