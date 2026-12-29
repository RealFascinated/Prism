package cc.fascinated.prism.platform.mcp.tool;

import static cc.fascinated.prism.support.McpTestClient.ok;
import static cc.fascinated.prism.support.TestJson.texts;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.DashboardFixtures;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.TestActorEngine;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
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
	private static final String VARIABLES = "[{\"name\":\"region\",\"property\":\"region\",\"default\":\"eu\"}]";
	private static final String PANELS = "[{\"id\":\"details\",\"title\":\"Details\",\"type\":\"row\",\"collapsed\":false,"
		+ "\"grid\":{\"x\":0,\"y\":0,\"w\":24,\"h\":1}},"
		+ PANEL.replace("\"y\":0,\"w\":12", "\"y\":1,\"w\":12") + "]";
	private static final String DEFINITION = DashboardFixtures.definition(VARIABLES, PANELS);

	@Autowired
	private PropertyRegistryService registryService;

	@Autowired
	private PackRegistry packRegistry;

	@Autowired
	private ApplicationContext context;

	private McpTestClient mcp;
	private Account owner;
	private UUID projectId;
	private UUID foreignProjectId;
	private String token;
	private String dashboardId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		mcp = new McpTestClient(port);
		owner = accounts().signUp();
		Account outsider = accounts().signUp();
		projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "web");
		foreignProjectId = ProjectFixtures.createProject(outsider, accounts().createOrg(outsider), "other");
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			event("purchase", "\"region\":\"eu\",\"plan\":\"pro\",\"amount\":10"),
			event("purchase", "\"region\":\"us\",\"plan\":\"free\",\"amount\":30"),
			event("purchase", "\"region\":\"eu\",\"plan\":\"pro\",\"amount\":20"),
			event("page_view", "\"path\":\"/home\""),
			event("login", "\"region\":\"eu\""));
		registryService.refreshProject(projectId);
		token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);
		Reply dashboard = owner.client().post("/api/v1/projects/" + projectId + "/dashboards",
			"{\"name\":\"Shop\",\"definition\":" + DEFINITION + "}");
		assertThat(dashboard.status()).as(String.valueOf(dashboard.body())).isEqualTo(201);
		dashboardId = dashboard.body().get("id").asString();
	}

	private static String event(String name, String properties) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + Instant.now().minusSeconds(60)
			+ "\",\"properties\":{" + properties + "}}";
	}

	private static Object panel(String json) {
		return MAPPER.readValue(json, Map.class);
	}

	@Test
	void listEventNamesReturnsNamesWithPrefixAndPages() throws Exception {
		assertThat(texts(ok(mcp.call(token, "list_event_names", projectId)).get("items"), "name")).containsExactly("login", "page_view",
			"purchase");
		assertThat(texts(ok(mcp.call(token, "list_event_names", projectId, "prefix", "PU")).get("items"), "name")).containsExactly("purchase");

		JsonNode first = ok(mcp.call(token, "list_event_names", projectId, "limit", 2));
		assertThat(texts(first.get("items"), "name")).containsExactly("login", "page_view");
		JsonNode second = ok(mcp.call(token, "list_event_names", projectId, "limit", 2, "cursor", first.get("nextCursor").asString()));
		assertThat(texts(second.get("items"), "name")).containsExactly("purchase");
		assertThat(second.has("nextCursor")).isFalse();
	}

	@Test
	void listEventPropertiesReturnsTypes() throws Exception {
		JsonNode items = ok(mcp.call(token, "list_event_properties", projectId, "eventName", "purchase")).get("items");

		assertThat(texts(items, "key")).containsExactly("amount", "plan", "region");
		assertThat(items.get(0).get("types").get(0).asString()).isEqualTo("number");
		assertThat(items.get(1).get("types").get(0).asString()).isEqualTo("string");
	}

	@Test
	void listPropertyValuesReturnsValuesByFrequency() throws Exception {
		JsonNode items = ok(mcp.call(token, "list_property_values", projectId, "key", "region", "eventName", "purchase")).get("items");

		assertThat(texts(items, "value")).containsExactly("eu", "us");
		assertThat(items.get(0).get("count").asInt()).isEqualTo(2);
		assertThat(texts(ok(mcp.call(token, "list_property_values", projectId, "key", "region", "prefix", "u")).get("items"), "value"))
			.containsExactly("us");
	}

	@Test
	void aProjectTheTokenCannotAccessIsRefused() throws Exception {
		ToolResult foreign = mcp.call(token, "list_event_names", Map.of("project", foreignProjectId.toString()));
		assertThat(foreign.isError()).isTrue();

		UUID other = ProjectFixtures.createProject(owner, jdbcOrgOf(projectId), "second");
		String restricted = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", "[\"" + other + "\"]");
		ToolResult notAllowed = mcp.call(restricted, "list_dashboards", Map.of("project", projectId.toString()));
		assertThat(notAllowed.isError()).isTrue();

		for (String tool : List.of("list_dashboards", "validate_dashboard", "preview_panel", "list_property_values",
			"list_actor_kinds")) {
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
		JsonNode items = ok(mcp.call(token, "list_dashboards", projectId)).get("items");
		assertThat(texts(items, "name")).containsExactly("Shop");
		assertThat(items.get(0).get("id").asString()).isEqualTo(dashboardId);

		JsonNode outline = ok(mcp.call(token, "get_dashboard", projectId, "dashboard", dashboardId));
		assertThat(outline.get("name").asString()).isEqualTo("Shop");
		assertThat(outline.get("version").asInt()).isEqualTo(1);
		assertThat(outline.has("definition")).isFalse();
		assertThat(outline.get("variables").get(0).get("default").asString()).isEqualTo("eu");
		assertThat(outline.get("panels").get(0).get("type").asString()).isEqualTo("row");
		assertThat(outline.get("panels").get(1).get("event").asString()).isEqualTo("purchase");
	}

	@Test
	void revisionsListAndRead() throws Exception {
		Reply updated = owner.client().put("/api/v1/projects/" + projectId + "/dashboards/" + dashboardId,
			"{\"name\":\"Shop v2\",\"definition\":" + DEFINITION + ",\"version\":1}");
		assertThat(updated.status()).isEqualTo(200);

		JsonNode page = ok(mcp.call(token, "list_revisions", projectId, "dashboard", dashboardId, "limit", 1));
		assertThat(page.get("items")).hasSize(1);
		assertThat(page.get("items").get(0).get("number").asInt()).isEqualTo(2);
		JsonNode older = ok(mcp.call(token, "list_revisions", projectId, "dashboard", dashboardId, "limit", 1, "cursor",
			page.get("nextCursor").asString()));
		assertThat(older.get("items").get(0).get("number").asInt()).isEqualTo(1);
		assertThat(older.has("nextCursor")).isFalse();

		JsonNode revision = ok(mcp.call(token, "get_revision", projectId, "dashboard", dashboardId, "revision", 1));
		assertThat(revision.get("name").asString()).isEqualTo("Shop");
		assertThat(revision.get("definition").get("panels")).hasSize(2);
		ToolResult missing = mcp.call(token, "get_revision", projectId, "dashboard", dashboardId, "revision", 99);
		assertThat(missing.isError()).isTrue();
		assertThat(missing.text()).contains("Revision not found");
	}

	@Test
	void validateCollectsEveryProblemWithItsTopic() throws Exception {
		String broken = "{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-24h\",\"to\":\"now\"},\"panels\":["
			+ "{\"id\":\"a\",\"title\":\"A\",\"type\":\"timeseries\",\"grid\":{\"x\":20,\"y\":0,\"w\":8,\"h\":4},"
			+ "\"query\":{\"aggregation\":\"count\"}},"
			+ "{\"id\":\"a\",\"title\":\"B\",\"type\":\"pie\",\"grid\":{\"x\":0,\"y\":4,\"w\":8,\"h\":4},"
			+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}},"
			+ "{\"id\":\"c\",\"title\":\"C\",\"type\":\"stat\",\"grid\":{\"x\":0,\"y\":8,\"w\":0,\"h\":4},"
			+ "\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}]}";

		JsonNode result = ok(mcp.call(token, "validate_dashboard", projectId, "definition", MAPPER.readValue(broken, Map.class)));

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
		JsonNode preview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(PANEL)));

		assertThat(preview.get("min").asDouble()).isEqualTo(15.0);
		assertThat(preview.get("max").asDouble()).isEqualTo(15.0);
	}

	@Test
	void previewCountsTableTotalRows() throws Exception {
		String table = "{\"type\":\"table\",\"query\":{\"event_name\":\"purchase\",\"group_by\":[\"region\"],"
			+ "\"metrics\":[{\"key\":\"total\",\"aggregation\":\"sum\",\"property\":\"amount\"}],"
			+ "\"order_by\":{\"by\":\"total\"}}}";

		JsonNode preview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(table)));

		assertThat(preview.get("totalRows").asInt()).isEqualTo(2);
	}

	@Test
	void regressionPreviewOfAnActorsPanelReportsItsCoverage() throws Exception {
		Instant now = Instant.now();
		UUID game = ActorKindFixtures.seedKindProject(jdbcTemplate, MAPPER, packRegistry, 90,
			now.minus(Duration.ofDays(30)));
		new TestActorEngine(context, now).publish(game);
		jdbcTemplate.update("UPDATE projects SET org_id = ? WHERE id = ?", jdbcOrgOf(projectId), game);
		String stat = "{\"type\":\"stat\",\"query\":{\"source\":\"actors\",\"actor_kind\":\"player\","
			+ "\"aggregation\":\"dau\",\"interval\":\"1d\"}}";

		JsonNode preview = ok(mcp.call(token, "preview_panel", game, "panel", panel(stat)));

		assertThat(preview.path("coverage").path("status").asString()).isIn("partial", "ready");
	}

	@Test
	void previewCountsAPlayerOnceInAPieAcrossSeveralHours() throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			join("alice", "1.21", 3), join("alice", "1.21", 2), join("alice", "1.21", 1), join("bob", "1.21", 1),
			join("carol", "1.20", 2));
		registryService.refreshProject(projectId);
		String pie = "{\"type\":\"pie\",\"query\":{\"event_name\":\"player_join\",\"group_by\":[\"version\"],"
			+ "\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"}]}}";

		JsonNode preview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(pie)));

		assertThat(preview.get("columns")).hasSize(2);
		assertThat(preview.get("rows")).hasSize(2);
		assertThat(preview.get("rows").get(0).toString()).isEqualTo("[\"1.21\",2.0]");
		assertThat(preview.get("rows").get(1).toString()).isEqualTo("[\"1.20\",1.0]");
		assertThat(preview.has("seriesCount")).isFalse();
	}

	private static String join(String actor, String version, int hoursAgo) {
		return "{\"event_name\":\"player_join\",\"actor_kind\":\"actor\",\"actor_id\":\"" + actor + "\",\"timestamp\":\""
			+ Instant.now().minusSeconds(hoursAgo * 3600L) + "\",\"properties\":{\"version\":\"" + version + "\"}}";
	}

	@Test
	void variablesFillFiltersAndAnUnusableValueIsDropped() throws Exception {
		String filtered = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${region}\"}]},"
			+ "\"display\":{\"reduce\":\"sum\"}}";
		String numeric = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"amount\",\"op\":\"gt\",\"value\":\"${minimum}\"}]},"
			+ "\"display\":{\"reduce\":\"sum\"}}";

		JsonNode filledPreview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(filtered), "variables",
			Map.of("region", "eu"), "time", Map.of("from", "now-2h", "to", "now")));
		assertThat(filledPreview.get("value").asDouble()).isEqualTo(2.0);
		assertThat(filledPreview.has("empty")).isFalse();

		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(filtered))).get("value").asDouble()).isEqualTo(3.0);
		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(filtered), "variables",
			Map.of("region", ""))).get("value").asDouble()).isEqualTo(3.0);
		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(numeric), "variables",
			Map.of("minimum", "15"))).get("value").asDouble()).isEqualTo(2.0);
		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(numeric), "variables",
			Map.of("minimum", "abc"))).get("value").asDouble()).isEqualTo(3.0);
	}

	@Test
	void previewOfAStatShowsTheReducedValueTheViewerShows() throws Exception {
		String total = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"sum\","
			+ "\"property\":\"amount\"},\"display\":{\"reduce\":\"sum\"}}";
		String highest = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"max\","
			+ "\"property\":\"amount\"},\"display\":{\"reduce\":\"max\"}}";

		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(total))).get("value").asDouble()).isEqualTo(60.0);
		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(highest))).get("value").asDouble()).isEqualTo(30.0);
	}

	@Test
	void previewDoesNotCallAZeroValueEmpty() throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, projectId, event("refund", "\"amount\":0"));
		registryService.refreshProject(projectId);
		String zero = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"refund\",\"aggregation\":\"avg\","
			+ "\"property\":\"amount\",\"interval\":\"auto\"}}";
		String nothing = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"plan\",\"op\":\"eq\",\"value\":\"none\"}],\"interval\":\"auto\"}}";

		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(zero))).has("empty")).isFalse();
		assertThat(ok(mcp.call(token, "preview_panel", projectId, "panel", panel(nothing))).get("empty").asBoolean()).isTrue();
	}

	@Test
	void previewReportsProblemsWithoutRunning() throws Exception {
		String invalid = "{\"type\":\"pie\",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\"}}";

		JsonNode preview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(invalid)));

		assertThat(preview.get("problems").get(0).get("path").asString()).isEqualTo("panels[0].query.group_by");
		assertThat(preview.get("problems").get(0).get("guideTopic").asString()).isEqualTo("queries");
		assertThat(preview.has("seriesCount")).isFalse();
	}

	@Test
	void previewHintsNameTheClosestEventAndMissingProperty() throws Exception {
		String typo = "{\"type\":\"stat\",\"query\":{\"event_name\":\"purchse\",\"aggregation\":\"count\"}}";
		JsonNode typoPreview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(typo)));
		assertThat(typoPreview.get("empty").asBoolean()).isTrue();
		assertThat(typoPreview.get("hints").get(0).asString()).contains("purchase");

		String unknownProperty = "{\"type\":\"timeseries\",\"query\":{\"event_name\":\"purchase\","
			+ "\"aggregation\":\"sum\",\"property\":\"amout\",\"filters\":[{\"property\":\"plan\",\"op\":\"eq\","
			+ "\"value\":\"enterprise\"}]}}";
		JsonNode propertyPreview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(unknownProperty)));
		assertThat(propertyPreview.get("empty").asBoolean()).isTrue();
		List<String> hints = new ArrayList<>();
		propertyPreview.get("hints").forEach((hint) -> hints.add(hint.asString()));
		assertThat(hints).anyMatch((hint) -> hint.contains("amount"));

		JsonNode oldRange = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(PANEL), "time",
			Map.of("from", "now-30d", "to", "now-20d")));
		assertThat(oldRange.get("hints").get(0).asString()).contains("last seen");
	}
}
