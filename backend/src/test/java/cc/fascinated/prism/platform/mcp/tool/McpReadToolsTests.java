package cc.fascinated.prism.platform.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The read and discovery tools through the real {@code /api/mcp} endpoint, over events that went in through the real
 * ingest endpoint and dashboards saved through the real API.
 */
class McpReadToolsTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final String PANEL = "{\"id\":\"orders\",\"title\":\"Orders\",\"type\":\"timeseries\","
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":{\"event_name\":\"purchase\","
		+ "\"aggregation\":\"avg\",\"property\":\"amount\",\"group_by\":[\"region\"],\"interval\":\"auto\","
		+ "\"filters\":[{\"property\":\"plan\",\"op\":\"eq\",\"value\":\"pro\"}]}}";
	private static final String DEFINITION = "{\"schema_version\":13,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},"
		+ "\"refresh\":\"1m\",\"variables\":[{\"name\":\"region\",\"property\":\"region\",\"default\":\"eu\"}],"
		+ "\"panels\":[{\"id\":\"details\",\"title\":\"Details\",\"type\":\"row\",\"collapsed\":false,"
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":24,\"h\":1}}," + PANEL.replace("\"y\":0,\"w\":12", "\"y\":1,\"w\":12")
		+ "]}";

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private PropertyRegistryService registryService;

	private McpTestClient mcp;
	private Account owner;
	private Account outsider;
	private UUID projectId;
	private UUID foreignProjectId;
	private String token;
	private String dashboardId;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		mcp = new McpTestClient(port);
		owner = accounts.signUp();
		outsider = accounts.signUp();
		projectId = createProject(owner, accounts.createOrg(owner), "web");
		foreignProjectId = createProject(outsider, accounts.createOrg(outsider), "other");
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			event("purchase", "\"region\":\"eu\",\"plan\":\"pro\",\"amount\":10"),
			event("purchase", "\"region\":\"us\",\"plan\":\"free\",\"amount\":30"),
			event("purchase", "\"region\":\"eu\",\"plan\":\"pro\",\"amount\":20"),
			event("page_view", "\"path\":\"/home\""),
			event("login", "\"region\":\"eu\""));
		registryService.refreshProject(projectId);
		token = createToken(owner, "[\"dashboards:read\"]", null);
		Reply dashboard = owner.client().post("/api/v1/projects/" + projectId + "/dashboards",
			"{\"name\":\"Shop\",\"definition\":" + DEFINITION + "}");
		assertThat(dashboard.status()).as(String.valueOf(dashboard.body())).isEqualTo(201);
		dashboardId = dashboard.body().get("id").asString();
	}

	private UUID createProject(Account account, UUID orgId, String slug) throws Exception {
		Reply project = account.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\"}");
		assertThat(project.status()).isEqualTo(201);
		return UUID.fromString(project.body().get("id").asString());
	}

	private String createToken(Account account, String scopesJson, String projectIdsJson) throws Exception {
		Reply created = account.client().post("/api/v1/user/access-tokens", "{\"name\":\"t-" + UUID.randomUUID()
			+ "\",\"scopes\":" + scopesJson + (projectIdsJson == null ? "" : ",\"projectIds\":" + projectIdsJson) + "}");
		assertThat(created.status()).isEqualTo(201);
		return created.body().get("token").asString();
	}

	private static String event(String name, String properties) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + Instant.now().minusSeconds(60)
			+ "\",\"properties\":{" + properties + "}}";
	}

	private ToolResult call(String tool, Object... arguments) throws Exception {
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

	private static List<String> texts(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach((element) -> values.add(element.get(field).asString()));
		return values;
	}

	private static Object panel(String json) {
		return MAPPER.readValue(json, Map.class);
	}

	@Test
	void listEventNamesReturnsNamesWithPrefixAndPages() throws Exception {
		assertThat(texts(ok(call("list_event_names")).get("items"), "name")).containsExactly("login", "page_view",
			"purchase");
		assertThat(texts(ok(call("list_event_names", "prefix", "PU")).get("items"), "name")).containsExactly("purchase");

		JsonNode first = ok(call("list_event_names", "limit", 2));
		assertThat(texts(first.get("items"), "name")).containsExactly("login", "page_view");
		JsonNode second = ok(call("list_event_names", "limit", 2, "cursor", first.get("nextCursor").asString()));
		assertThat(texts(second.get("items"), "name")).containsExactly("purchase");
		assertThat(second.has("nextCursor")).isFalse();
		assertThat(first.get("items").get(0).get("firstSeen").asString()).endsWith("Z");
	}

	@Test
	void paginationRejectsBadLimitsAndCursors() throws Exception {
		assertThat(call("list_event_names", "limit", 0).isError()).isTrue();
		ToolResult tooMany = call("list_event_names", "limit", 51);
		assertThat(tooMany.isError()).isTrue();
		assertThat(tooMany.text()).contains("limit must be between 1 and 50");
		assertThat(call("list_event_names", "cursor", "abc").isError()).isTrue();
	}

	@Test
	void listEventPropertiesReturnsTypes() throws Exception {
		JsonNode items = ok(call("list_event_properties", "eventName", "purchase")).get("items");

		assertThat(texts(items, "key")).containsExactly("amount", "plan", "region");
		assertThat(items.get(0).get("types").get(0).asString()).isEqualTo("number");
		assertThat(items.get(1).get("types").get(0).asString()).isEqualTo("string");
	}

	@Test
	void listPropertyValuesReturnsValuesByFrequency() throws Exception {
		JsonNode items = ok(call("list_property_values", "key", "region", "eventName", "purchase")).get("items");

		assertThat(texts(items, "value")).containsExactly("eu", "us");
		assertThat(items.get(0).get("count").asInt()).isEqualTo(2);
		assertThat(texts(ok(call("list_property_values", "key", "region", "prefix", "u")).get("items"), "value"))
			.containsExactly("us");
	}

	@Test
	void aProjectTheTokenCannotAccessIsRefused() throws Exception {
		ToolResult foreign = mcp.call(token, "list_event_names", Map.of("project", foreignProjectId.toString()));
		assertThat(foreign.isError()).isTrue();
		assertThat(foreign.text()).contains("Project not found");

		UUID other = createProject(owner, jdbcOrgOf(projectId), "second");
		String restricted = createToken(owner, "[\"dashboards:read\"]", "[\"" + other + "\"]");
		ToolResult notAllowed = mcp.call(restricted, "list_dashboards", Map.of("project", projectId.toString()));
		assertThat(notAllowed.isError()).isTrue();
		assertThat(notAllowed.text()).contains("cannot access project");

		for (String tool : List.of("list_dashboards", "validate_dashboard", "preview_panel", "list_property_values")) {
			Map<String, Object> arguments = new LinkedHashMap<>();
			arguments.put("project", foreignProjectId.toString());
			arguments.put("key", "region");
			arguments.put("definition", Map.of());
			arguments.put("panel", Map.of());
			assertThat(mcp.call(token, tool, arguments).isError()).as(tool).isTrue();
		}
	}

	private UUID jdbcOrgOf(UUID project) {
		return jdbcTemplate.queryForObject("SELECT org_id FROM projects WHERE id = ?", UUID.class, project);
	}

	@Test
	void listDashboardsAndGetDashboardOutline() throws Exception {
		JsonNode items = ok(call("list_dashboards")).get("items");
		assertThat(texts(items, "name")).containsExactly("Shop");
		assertThat(items.get(0).get("id").asString()).isEqualTo(dashboardId);

		JsonNode outline = ok(call("get_dashboard", "dashboard", dashboardId));
		assertThat(outline.get("name").asString()).isEqualTo("Shop");
		assertThat(outline.get("version").asInt()).isEqualTo(1);
		assertThat(outline.get("refresh").asString()).isEqualTo("1m");
		assertThat(outline.has("definition")).isFalse();
		assertThat(outline.get("variables").get(0).get("default").asString()).isEqualTo("eu");
		JsonNode row = outline.get("panels").get(0);
		assertThat(row.get("type").asString()).isEqualTo("row");
		assertThat(row.has("query")).isFalse();
		JsonNode panel = outline.get("panels").get(1);
		assertThat(panel.get("event").asString()).isEqualTo("purchase");
		assertThat(panel.get("query").asString()).isEqualTo("avg(amount) by region, auto, 1 filter");
		assertThat(panel.get("grid").get("w").asInt()).isEqualTo(12);
	}

	@Test
	void getDashboardReturnsTheDefinitionOnRequest() throws Exception {
		JsonNode full = ok(call("get_dashboard", "dashboard", dashboardId, "includeDefinition", true));

		assertThat(full.get("definition").get("panels")).hasSize(2);
		assertThat(full.get("definition").get("schema_version").asInt()).isEqualTo(13);
	}

	@Test
	void anUnknownDashboardIsAnError() throws Exception {
		ToolResult missing = call("get_dashboard", "dashboard", UUID.randomUUID().toString());
		assertThat(missing.isError()).isTrue();
		assertThat(missing.text()).contains("Dashboard not found");

		ToolResult malformed = call("get_dashboard", "dashboard", "not-an-id");
		assertThat(malformed.isError()).isTrue();
		assertThat(malformed.text()).contains("dashboard must be an id");
		assertThat(call("list_revisions", "dashboard", UUID.randomUUID().toString()).isError()).isTrue();
	}

	@Test
	void revisionsListAndRead() throws Exception {
		Reply updated = owner.client().put("/api/v1/projects/" + projectId + "/dashboards/" + dashboardId,
			"{\"name\":\"Shop v2\",\"definition\":" + DEFINITION + ",\"version\":1}");
		assertThat(updated.status()).isEqualTo(200);

		JsonNode page = ok(call("list_revisions", "dashboard", dashboardId, "limit", 1));
		assertThat(page.get("items")).hasSize(1);
		assertThat(page.get("items").get(0).get("number").asInt()).isEqualTo(2);
		assertThat(page.get("items").get(0).get("name").asString()).isEqualTo("Shop v2");
		assertThat(page.get("items").get(0).has("definition")).isFalse();
		JsonNode older = ok(call("list_revisions", "dashboard", dashboardId, "limit", 1, "cursor",
			page.get("nextCursor").asString()));
		assertThat(older.get("items").get(0).get("number").asInt()).isEqualTo(1);
		assertThat(older.has("nextCursor")).isFalse();

		JsonNode revision = ok(call("get_revision", "dashboard", dashboardId, "revision", 1));
		assertThat(revision.get("name").asString()).isEqualTo("Shop");
		assertThat(revision.get("definition").get("panels")).hasSize(2);
		ToolResult missing = call("get_revision", "dashboard", dashboardId, "revision", 99);
		assertThat(missing.isError()).isTrue();
		assertThat(missing.text()).contains("Revision not found");
	}

	@Test
	void schemaAndGuideAreServed() throws Exception {
		JsonNode schema = ok(call("get_dashboard_schema"));
		assertThat(schema.get("properties").get("schema_version").get("const").asInt()).isEqualTo(13);

		ToolResult index = call("get_dashboard_guide");
		assertThat(index.isError()).isFalse();
		assertThat(index.text()).contains("`recipes`").contains("`pitfalls`");
		ToolResult recipes = call("get_dashboard_guide", "topic", "recipes");
		assertThat(recipes.text()).contains("# Recipes").doesNotContain("{{");
		ToolResult unknown = call("get_dashboard_guide", "topic", "nope");
		assertThat(unknown.isError()).isTrue();
		assertThat(unknown.text()).contains("Topics:");
	}

	@Test
	void validateAcceptsAGoodDefinition() throws Exception {
		JsonNode result = ok(call("validate_dashboard", "definition", MAPPER.readValue(DEFINITION, Map.class)));

		assertThat(result.get("valid").asBoolean()).isTrue();
		assertThat(result.get("problems")).isEmpty();
	}

	@Test
	void validateCollectsEveryProblemWithItsTopic() throws Exception {
		String broken = "{\"schema_version\":13,\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},\"panels\":["
			+ "{\"id\":\"a\",\"title\":\"A\",\"type\":\"timeseries\",\"grid\":{\"x\":20,\"y\":0,\"w\":8,\"h\":4},"
			+ "\"query\":{\"aggregation\":\"count\"}},"
			+ "{\"id\":\"a\",\"title\":\"B\",\"type\":\"pie\",\"grid\":{\"x\":0,\"y\":4,\"w\":8,\"h\":4},"
			+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}},"
			+ "{\"id\":\"c\",\"title\":\"C\",\"type\":\"stat\",\"grid\":{\"x\":0,\"y\":8,\"w\":0,\"h\":4},"
			+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}]}";

		JsonNode result = ok(call("validate_dashboard", "definition", MAPPER.readValue(broken, Map.class)));

		assertThat(result.get("valid").asBoolean()).isFalse();
		JsonNode problems = result.get("problems");
		assertThat(texts(problems, "path")).contains("panels[0].grid", "panels[0].query", "panels[1].id",
			"panels[1].query.group_by", "panels[2].grid.w");
		for (JsonNode problem : problems) {
			assertThat(problem.get("reason").asString()).isNotBlank();
			assertThat(problem.get("guideTopic").asString()).isNotBlank();
		}
		assertThat(problems.get(0).get("guideTopic").asString()).isEqualTo("layout");
	}

	@Test
	void previewSummarisesATimeSeries() throws Exception {
		JsonNode preview = ok(call("preview_panel", "panel", panel(PANEL)));

		assertThat(preview.get("seriesCount").asInt()).isEqualTo(1);
		assertThat(preview.get("points").asInt()).isEqualTo(1);
		assertThat(preview.get("min").asDouble()).isEqualTo(15.0);
		assertThat(preview.get("max").asDouble()).isEqualTo(15.0);
		assertThat(preview.has("problems")).isFalse();
		assertThat(preview.has("hints")).isFalse();
		assertThat(preview.get("series").get(0).get("group").get("region").asString()).isNotBlank();
	}

	@Test
	void previewSummarisesATableAndCapsRows() throws Exception {
		String table = "{\"type\":\"table\",\"query\":{\"event_name\":\"purchase\",\"group_by\":[\"region\"],"
			+ "\"metrics\":[{\"key\":\"total\",\"aggregation\":\"sum\",\"property\":\"amount\"}],"
			+ "\"order_by\":{\"by\":\"total\"}}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(table)));

		assertThat(preview.get("columns")).hasSize(2);
		assertThat(preview.get("rows")).hasSize(2);
		assertThat(preview.get("rows").toString()).contains("eu").contains("us");
		assertThat(preview.get("totalRows").asInt()).isEqualTo(2);
		assertThat(preview.get("truncated").asBoolean()).isFalse();
	}

	@Test
	void previewCountsAPlayerOnceInAPieAcrossSeveralHours() throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			join("alice", "1.21", 3), join("alice", "1.21", 2), join("alice", "1.21", 1), join("bob", "1.21", 1),
			join("carol", "1.20", 2));
		registryService.refreshProject(projectId);
		String pie = "{\"type\":\"pie\",\"query\":{\"event_name\":\"player_join\",\"group_by\":[\"version\"],"
			+ "\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"}]}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(pie)));

		assertThat(preview.get("columns")).hasSize(2);
		assertThat(preview.get("rows")).hasSize(2);
		assertThat(preview.get("rows").get(0).toString()).isEqualTo("[\"1.21\",2.0]");
		assertThat(preview.get("rows").get(1).toString()).isEqualTo("[\"1.20\",1.0]");
		assertThat(preview.has("seriesCount")).isFalse();
	}

	private static String join(String actor, String version, int hoursAgo) {
		return "{\"event_name\":\"player_join\",\"actor_id\":\"" + actor + "\",\"timestamp\":\""
			+ Instant.now().minusSeconds(hoursAgo * 3600L) + "\",\"properties\":{\"version\":\"" + version + "\"}}";
	}

	@Test
	void previewFillsVariablesAndAcceptsATimeRange() throws Exception {
		String filtered = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${region}\"}]},"
			+ "\"display\":{\"reduce\":\"sum\"}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(filtered), "variables", Map.of("region", "eu"),
			"time", Map.of("from", "now-2h", "to", "now")));

		assertThat(preview.get("value").asDouble()).isEqualTo(2.0);
		assertThat(preview.has("empty")).isFalse();
	}

	@Test
	void previewOfAStatShowsTheReducedValueTheViewerShows() throws Exception {
		String total = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"sum\","
			+ "\"property\":\"amount\"},\"display\":{\"reduce\":\"sum\"}}";
		String highest = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"max\","
			+ "\"property\":\"amount\"},\"display\":{\"reduce\":\"max\"}}";

		assertThat(ok(call("preview_panel", "panel", panel(total))).get("value").asDouble()).isEqualTo(60.0);
		assertThat(ok(call("preview_panel", "panel", panel(highest))).get("value").asDouble()).isEqualTo(30.0);
	}

	@Test
	void previewDropsTheFilterOfAVariableThatIsNotGivenOrNotANumber() throws Exception {
		String filtered = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${region}\"}]},"
			+ "\"display\":{\"reduce\":\"sum\"}}";
		String numeric = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"amount\",\"op\":\"gt\",\"value\":\"${minimum}\"}]},"
			+ "\"display\":{\"reduce\":\"sum\"}}";

		JsonNode none = ok(call("preview_panel", "panel", panel(filtered)));
		JsonNode empty = ok(call("preview_panel", "panel", panel(filtered), "variables", Map.of("region", "")));
		JsonNode number = ok(call("preview_panel", "panel", panel(numeric), "variables", Map.of("minimum", "15")));
		JsonNode text = ok(call("preview_panel", "panel", panel(numeric), "variables", Map.of("minimum", "abc")));

		assertThat(none.get("value").asDouble()).isEqualTo(3.0);
		assertThat(empty.get("value").asDouble()).isEqualTo(3.0);
		assertThat(number.get("value").asDouble()).isEqualTo(2.0);
		assertThat(text.get("value").asDouble()).isEqualTo(3.0);
	}

	@Test
	void previewDoesNotCallAZeroValueEmpty() throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, projectId, event("refund", "\"amount\":0"));
		registryService.refreshProject(projectId);
		String zero = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"refund\",\"aggregation\":\"avg\","
			+ "\"property\":\"amount\",\"interval\":\"auto\"}}";
		String nothing = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"plan\",\"op\":\"eq\",\"value\":\"none\"}],\"interval\":\"auto\"}}";

		assertThat(ok(call("preview_panel", "panel", panel(zero))).has("empty")).isFalse();
		assertThat(ok(call("preview_panel", "panel", panel(nothing))).get("empty").asBoolean()).isTrue();
	}

	@Test
	void previewReportsProblemsWithoutRunning() throws Exception {
		String invalid = "{\"type\":\"pie\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(invalid)));

		assertThat(preview.get("problems").get(0).get("path").asString()).isEqualTo("panels[0].query.group_by");
		assertThat(preview.get("problems").get(0).get("guideTopic").asString()).isEqualTo("queries");
		assertThat(preview.has("seriesCount")).isFalse();
		assertThat(call("preview_panel", "panel", panel("{\"type\":\"row\"}")).isError()).isTrue();
		assertThat(call("preview_panel", "panel", panel(PANEL), "time", Map.of("from", "yesterday")).isError())
			.isTrue();
	}

	@Test
	void previewHintsAtTheClosestNameWhenTheEventWasNeverSeen() throws Exception {
		String typo = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchse\",\"aggregation\":\"count\"}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(typo)));

		assertThat(preview.get("empty").asBoolean()).isTrue();
		assertThat(preview.get("hints").get(0).asString()).contains("No event named purchse")
			.contains("Closest names: purchase");
	}

	@Test
	void previewHintsAtAMissingPropertyAndAnEmptyRange() throws Exception {
		String unknownProperty = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"purchase\","
			+ "\"aggregation\":\"sum\",\"property\":\"amout\",\"filters\":[{\"property\":\"plan\",\"op\":\"eq\","
			+ "\"value\":\"enterprise\"}]}}";

		JsonNode preview = ok(call("preview_panel", "panel", panel(unknownProperty)));

		assertThat(preview.get("empty").asBoolean()).isTrue();
		List<String> hints = new ArrayList<>();
		preview.get("hints").forEach((hint) -> hints.add(hint.asString()));
		assertThat(hints).anyMatch((hint) -> hint.contains("The property amout has not been seen on purchase")
			&& hint.contains("amount"));

		JsonNode oldRange = ok(call("preview_panel", "panel", panel(PANEL), "time",
			Map.of("from", "now-30d", "to", "now-20d")));
		assertThat(oldRange.get("hints").get(0).asString()).contains("last seen");
	}
}
