package cc.fascinated.prism.analytics.dashboard.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import cc.fascinated.prism.analytics.query.service.ActorQueryService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseProperties;
import cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.DashboardFixtures;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DashboardDefinitionValidatorTests {

	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final String PURCHASES = "{\"event_name\":\"purchase\",\"aggregation\":\"count\"}";

	private final JsonMapper mapper = JsonMapper.builder().build();
	private final QueryProperties queryProperties = TestProperties.query();
	private final ActorQueryService actorQueryService = Mockito.mock(ActorQueryService.class);
	private final DashboardDefinitionValidator validator = new DashboardDefinitionValidator(
		QueryCompilers.create(queryProperties, TestProperties.ingest()), actorQueryService,
		TestProperties.ingest(), queryProperties, mapper,
		Clock.fixed(Instant.parse("2026-03-01T12:00:00Z"), ZoneOffset.UTC));

	private static String panel(String id, String grid, String query) {
		return "{\"id\":\"" + id + "\",\"title\":\"Orders\",\"type\":\"timeseries\",\"grid\":" + grid + ",\"query\":"
			+ query + "}";
	}

	private static String document(String variables, String... panels) {
		String panelsJson = "[" + String.join(",", panels) + "]";
		return variables == null ? DashboardFixtures.definition(panelsJson)
			: DashboardFixtures.definition(variables, panelsJson);
	}

	private static String grid(int x, int y, int w, int h) {
		return "{\"x\":" + x + ",\"y\":" + y + ",\"w\":" + w + ",\"h\":" + h + "}";
	}

	private void assertInvalid(String json, String... messageParts) throws Exception {
		JsonNode definition = mapper.readTree(json);
		assertThatThrownBy(() -> validator.validate(PROJECT, definition)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> {
				assertThat(exception.getCode()).isEqualTo("invalid_dashboard");
				assertThat(exception.getMessage()).contains(messageParts);
			});
	}

	@Test
	void explainsTheAcceptedTimeSyntax() throws Exception {
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES)).replace("\"now-24h\"", "\"-24h\""),
			"time.from", "now-24h");
	}

	@Test
	void acceptsAFullDefinition() throws Exception {
		String query = "{\"event_name\":\"order_placed\",\"aggregation\":\"sum\",\"property\":\"amount\","
			+ "\"group_by\":[\"region\"],\"filters\":[{\"property\":\"region\",\"op\":\"in\",\"value\":\"${region}\"},"
			+ "{\"property\":\"items\",\"op\":\"gt\",\"value\":\"${minimum}\"},"
			+ "{\"property\":\"plan\",\"op\":\"eq\",\"value\":\"pro\"}],\"interval\":\"auto\"}";
		String variables = "[{\"name\":\"region\",\"label\":\"Region\",\"property\":\"region\",\"default\":\"eu\"},"
			+ "{\"name\":\"minimum\",\"property\":\"items\",\"default\":2}]";
		ValidatedDefinition validated = validator.validate(PROJECT,
			mapper.readTree(document(variables, panel("p1", grid(0, 0, 12, 8), query),
				panel("p2", grid(12, 0, 12, 8), PURCHASES))));
		assertThat(validated.schemaVersion()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		assertThat(validated.definition().toString()).isEqualTo(validated.json());
		assertThat(mapper.readTree(validated.json()).path("panels")).hasSize(2);
	}

	@Test
	void refusesAnActorsPanelThatThePlanRejects() throws Exception {
		doThrow(new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", "cohort metrics need at least one horizon_days value"))
			.when(actorQueryService).checkDefinition(eq(PROJECT), any());
		String actorsPanel = "{\"source\":\"actors\",\"actor_kind\":\"generic\",\"aggregation\":\"retention\",\"interval\":\"1d\"}";
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), actorsPanel)), "panels[0].query", "horizon_days");
	}

	@Test
	void acceptsAnActorsPanelAtTheCurrentVersion() throws Exception {
		String actorsPanel = "{\"source\":\"actors\",\"actor_kind\":\"generic\",\"aggregation\":\"dau\",\"interval\":\"1d\"}";
		ValidatedDefinition validated = validator.validate(PROJECT,
			mapper.readTree(document(null, panel("p1", grid(0, 0, 12, 8), actorsPanel))));
		assertThat(validated.schemaVersion()).isEqualTo(20);
	}

	private String metricsPanel(String querySuffix) {
		return document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"source\":\"metrics\",\"metric\":\"http_requests\"" + querySuffix + "}"));
	}

	@Test
	void acceptsMetricsPanels() throws Exception {
		validator.validate(PROJECT, mapper.readTree(metricsPanel(
			",\"aggregation\":\"rate\",\"per\":\"1s\",\"group_by\":[\"route\"],\"interval\":\"auto\"")));
		validator.validate(PROJECT, mapper.readTree(metricsPanel(",\"aggregation\":\"p95\",\"min_interval\":\"1m\"")));
	}

	@Test
	void rejectsMetricsPanelsThatMixInEventConcepts() throws Exception {
		assertInvalid(metricsPanel(",\"aggregation\":\"sum\",\"event_name\":\"purchase\""), "panels[0].query");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"metric\":\"http_requests\",\"aggregation\":\"count\"}")),
			"panels[0].query");
		assertInvalid(metricsPanel(",\"aggregation\":\"unique\",\"property\":\"route\""), "panels[0].query");
		assertInvalid(metricsPanel(",\"aggregation\":\"sum\",\"cohort\":{\"event_name\":\"purchase\"}"),
			"panels[0].query");
		assertInvalid(metricsPanel(",\"aggregation\":\"sum\",\"inner\":{\"aggregation\":\"count\"}"),
			"panels[0].query");
	}

	@Test
	void acceptsAnEmptyDashboard() throws Exception {
		validator.validate(PROJECT, mapper.readTree(document(null)));
	}

	@Test
	void rejectsWrongShapeWithThePlaceOfTheProblem() throws Exception {
		assertInvalid(document(null, panel("p1", grid(0, 0, 25, 8), PURCHASES)), "panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES), panel("p2", "{\"x\":0}", PURCHASES)),
			"panels[1]");
		assertInvalid("{\"schema_version\":1,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[]}",
			"schema_version: must be " + DashboardMigrator.CURRENT_VERSION);
		assertInvalid("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"panels\":[]}", "time");
		assertInvalid(document(null).replace("\"now-24h\"", "\"yesterday\""), "time.from");
	}

	@Test
	void rejectsUnknownPanelTypesAndFields() throws Exception {
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("timeseries", "gauge")),
			"panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("\"title\"", "\"colour\":1,\"title\"")),
			"panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"from\":\"2026-01-01T00:00:00Z\"}")), "panels[0]");
	}

	@Test
	void acceptsAnyNumberOfPanels() throws Exception {
		String[] panels = new String[120];
		for (int index = 0; index < panels.length; index++) {
			panels[index] = panel("p" + index, grid(0, index, 12, 1), PURCHASES);
		}
		validator.validate(PROJECT, mapper.readTree(document(null, panels)));
	}

	@Test
	void rejectsPanelsThatDoNotFitTheGrid() throws Exception {
		assertInvalid(document(null, panel("p1", grid(20, 0, 12, 8), PURCHASES)), "panels[0].grid", "24");
	}

	@Test
	void rejectsRepeatedIds() throws Exception {
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES), panel("p1", grid(12, 0, 12, 8), PURCHASES)),
			"panels[1].id");
		assertInvalid(document("[{\"name\":\"a\",\"property\":\"x\"},{\"name\":\"a\",\"property\":\"y\"}]"),
			"variables[1]");
	}

	@Test
	void rejectsBadVariableProperties() throws Exception {
		assertInvalid(document("[{\"name\":\"a\",\"property\":\"not valid\"}]"), "variables[0].property");
	}

	@Test
	void namesThePanelWhoseQueryIsInvalid() throws Exception {
		String badAggregation = "{\"event_name\":\"purchase\",\"aggregation\":\"median\"}";
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES), panel("p2", grid(12, 0, 12, 8), badAggregation)),
			"panels[1].query", "aggregation");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{\"aggregation\":\"count\"}")), "panels[0].query",
			"event_name");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"group_by\":[\"a b\"]}")), "panels[0].query");
	}

	@Test
	void rejectsFiltersThatUseAnUnknownVariable() throws Exception {
		String query = "{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"filters\":[{\"property\":\"region\",\"op\":\"eq\",\"value\":\"${missing}\"}]}";
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), query)), "panels[0].query.filters[0]", "missing");
	}

	@Test
	void requiresAnActorKindOnlyForActorIdVariables() throws Exception {
		assertInvalid(document("[{\"name\":\"player\",\"property\":\"actor_id\"}]"), "variables[0]", "actor_kind");
		assertInvalid(document("[{\"name\":\"region\",\"property\":\"region\",\"actor_kind\":\"generic\"}]"), "variables[0]");
	}

	@Test
	void requiresTheVariablesKindOnAQueryFilteredByAnActorVariable() throws Exception {
		String variables = "[{\"name\":\"player\",\"property\":\"actor_id\",\"actor_kind\":\"generic\"}]";
		String filter = "\"filters\":[{\"property\":\"actor_id\",\"op\":\"eq\",\"value\":\"${player}\"}]";
		assertInvalid(document(variables, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"actor_kind\":\"minecraft\"," + filter + "}")),
			"panels[0].query.filters[0]", "holds actors of kind generic");
		assertInvalid(document(variables, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\"," + filter + "}")),
			"panels[0].query.filters[0]", "holds actors of kind generic");
		validator.validate(PROJECT, mapper.readTree(document(variables, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"actor_kind\":\"generic\"," + filter + "}"))));
	}

	@Test
	void acceptsAnActorsPanelAndRejectsActorFieldsOnOtherSources() throws Exception {
		JsonNode actorsDefinition = mapper.readTree(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"source\":\"actors\",\"aggregation\":\"dau\",\"actor_kind\":\"generic\",\"interval\":\"1d\"}")));
		validator.validate(PROJECT, actorsDefinition);
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"horizon_days\":[7]}")),
			"panels[0].query.horizon_days", "only the actors source");
	}

	private static String row(String id, int y, String extra) {
		return "{\"id\":\"" + id + "\",\"title\":\"Section\",\"type\":\"row\"" + extra + ",\"grid\":"
			+ grid(0, y, 24, 1) + "}";
	}

	@Test
	void acceptsRowsWithAndWithoutCollapsedAndStoresItExplicitly() throws Exception {
		ValidatedDefinition validated = validator.validate(PROJECT, mapper.readTree(document(null,
			row("r1", 0, ""), panel("p1", grid(0, 1, 12, 8), PURCHASES), row("r2", 9, ",\"collapsed\":true"))));
		assertThat(mapper.readTree(validated.json()).path("panels").get(2).path("collapsed").asBoolean()).isTrue();
		assertThat(mapper.readTree(validated.json()).path("panels").get(0).path("collapsed").asBoolean(true)).isFalse();
	}

	@Test
	void rejectsBadRows() throws Exception {
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES), row("r1", 8, "").replace(
			"\"query\"", "") .replace("\"grid\"", "\"query\":" + PURCHASES + ",\"grid\"")), "panels[1]");
		assertInvalid(document(null, row("r1", 0, "").replace("\"w\":24", "\"w\":12")), "panels[0].grid.w");
		assertInvalid(document(null, row("r1", 0, "").replace("\"h\":1", "\"h\":2")), "panels[0].grid.h");
		assertInvalid(document(null, row("r1", 0, ",\"collapsed\":\"yes\"")), "panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("\"title\"",
			"\"collapsed\":true,\"title\"")), "panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES).replace(",\"query\":" + PURCHASES, "")),
			"panels[0]");
		assertInvalid(document(null, row("r1", 0, ""), row("r1", 1, "")), "panels[1].id");
	}

	@Test
	void acceptsAndKeepsPanelDescriptions() throws Exception {
		ValidatedDefinition validated = validator.validate(PROJECT, mapper.readTree(document(null,
			panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("\"title\"", "\"description\":\"Orders per day\",\"title\""))));
		assertThat(mapper.readTree(validated.json()).path("panels").get(0).path("description").asString())
			.isEqualTo("Orders per day");
		String longest = "a".repeat(300);
		validator.validate(PROJECT, mapper.readTree(document(null,
			panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("\"title\"", "\"description\":\"" + longest + "\",\"title\""))));
	}

	@Test
	void rejectsBadPanelDescriptions() throws Exception {
		for (String description : new String[] {"\"\"", "\"   \"", "\"" + "a".repeat(301) + "\"", "5"}) {
			assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), PURCHASES).replace("\"title\"",
				"\"description\":" + description + ",\"title\"")), "panels[0].description");
		}
		assertInvalid(document(null, row("r1", 0, ",\"description\":\"Section help\"")), "panels[0]");
	}

	private static final String TABLE_QUERY = "{\"event_name\":\"first-action\",\"group_by\":[\"action\"],"
		+ "\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"},"
		+ "{\"key\":\"reached\",\"aggregation\":\"share_of_cohort\"}],"
		+ "\"order_by\":{\"by\":\"players\",\"direction\":\"desc\"},\"limit\":15,"
		+ "\"cohort\":{\"event_name\":\"player-quit\",\"filters\":[{\"property\":\"server_type\",\"op\":\"eq\",\"value\":\"${type}\"}]}}";
	private static final String TYPE_VARIABLE = "[{\"name\":\"type\",\"property\":\"server_type\"}]";

	private static String tablePanel(String query, String display) {
		return "{\"id\":\"t1\",\"title\":\"First actions\",\"type\":\"table\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":"
			+ query + (display == null ? "" : ",\"display\":" + display) + "}";
	}

	@Test
	void acceptsATableWithCohortAndDisplay() throws Exception {
		String display = "{\"columns\":{\"players\":{\"label\":\"Players\",\"format\":\"duration_ms\",\"decimals\":1},"
			+ "\"action\":{\"label\":\"First action\"}},\"value_format\":\"humanize\","
			+ "\"value_labels\":{\"dig_down\":\"Digging\"}}";
		validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, display))));
	}

	@Test
	void acceptsEveryValueFormatOnAPanel() throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			for (JsonNode format : mapper.readTree(stream).at("/$defs/valueFormat/enum")) {
				validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
					tablePanel(TABLE_QUERY, "{\"format\":\"" + format.asString() + "\",\"decimals\":10}"))));
			}
		}
	}

	@Test
	void acceptsTheRateCpuAndPerOperationFormatsOnPanelsAndColumns() throws Exception {
		for (String format : List.of("milliseconds_per_second", "cpu_cores", "events_per_hour", "per_minute", "bytes_per_event", "ratio",
			"short_si", "datetime_s", "percentage_points", "bytes_per_day")) {
			validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
				tablePanel(TABLE_QUERY, "{\"format\":\"" + format + "\"}"))));
			validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
				tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"format\":\"" + format + "\"}}}"))));
		}
	}

	@Test
	void rejectsAnUnknownRateFormatOnAColumn() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"format\":\"events_per_fortnight\"}}}")),
			"panels[0].display.columns.players.format");
	}

	@Test
	void validatesTableQueriesWithTheCompiler() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY.replace("\"limit\":15", "\"limit\":99"), null)),
			"panels[0].query", "limit");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY.replace("\"limit\":15", "\"limit\":"
			+ (queryProperties.maxGroups() + 1)), null)), "panels[0].query.limit", "" + queryProperties.maxGroups());
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY.replace("\"by\":\"players\"", "\"by\":\"nope\""), null)),
			"panels[0].query", "order_by.by");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY.replace("\"event_name\":\"first-action\"",
			"\"event_name\":\"first-action\",\"aggregation\":\"count\""), null)), "panels[0].query", "metrics");
		assertInvalid(document(null, tablePanel(TABLE_QUERY, null)), "panels[0].query.cohort.filters[0]",
			"unknown variable type");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), TABLE_QUERY).replace("timeseries", "bar")),
			"panels[0].query.metrics", "only table, time-series, stat and pie panels");
	}

	@Test
	void rejectsBadDisplaySettingsWithTheirPath() throws Exception {
		String other = "{\"id\":\"p0\",\"title\":\"Orders\",\"type\":\"stat\",\"grid\":" + grid(12, 0, 12, 8) + ",\"query\":" + PURCHASES + "}";
		assertInvalid(document(TYPE_VARIABLE, other, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"label\":\"\"}}}")),
			"panels[1].display.columns.players.label");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"label\":\"" + "x".repeat(65) + "\"}}}")),
			"panels[0].display.columns.players.label");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"decimals\":11}}}")),
			"panels[0].display.columns.players.decimals");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"format\":\"furlongs\"}}}")),
			"panels[0].display.columns.players.format");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"unit\":\"min\"}}}")),
			"panels[0].display.columns.players");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"format\":\"bytes\",\"decimals\":-1}")),
			"panels[0].display.decimals");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"format\":\"shout\"}")),
			"panels[0].display.format");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"value_format\":\"shout\"}")),
			"panels[0].display.value_format");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"value_labels\":{\"a\":\"\"}}")),
			"panels[0].display.value_labels.a");
		StringBuilder labels = new StringBuilder("{\"value_labels\":{");
		for (int index = 0; index < 101; index++) {
			labels.append(index == 0 ? "" : ",").append("\"k").append(index).append("\":\"v\"");
		}
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, labels.append("}}").toString())),
			"panels[0].display.value_labels");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"colour\":\"red\"}")), "panels[0].display");
	}

	@Test
	void acceptsThresholdsOnStatPanelsAndTableColumns() throws Exception {
		String rules = "[{\"op\":\"lt\",\"value\":15,\"color\":\"red\"},{\"op\":\"gte\",\"value\":19.5,\"color\":\"green\"}]";
		validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
			tablePanel(TABLE_QUERY, "{\"columns\":{\"players\":{\"thresholds\":" + rules + "}}}"))));
		String stat = "{\"id\":\"p0\",\"title\":\"Orders\",\"type\":\"stat\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":"
			+ PURCHASES + ",\"display\":{\"thresholds\":" + rules + "}}";
		validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE, stat)));
	}

	@Test
	void rejectsBadThresholdsWithTheirPath() throws Exception {
		String stat = "{\"id\":\"p0\",\"title\":\"Orders\",\"type\":\"stat\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":"
			+ PURCHASES + ",\"display\":{\"thresholds\":%s}}";
		assertInvalid(document(TYPE_VARIABLE, stat.formatted("[{\"op\":\"ne\",\"value\":1,\"color\":\"red\"}]")),
			"panels[0].display.thresholds[0].op");
		assertInvalid(document(TYPE_VARIABLE, stat.formatted("[{\"op\":\"lt\",\"value\":\"x\",\"color\":\"red\"}]")),
			"panels[0].display.thresholds[0].value");
		assertInvalid(document(TYPE_VARIABLE, stat.formatted("[{\"op\":\"lt\",\"value\":1,\"color\":\"pink\"}]")),
			"panels[0].display.thresholds[0].color");
		assertInvalid(document(TYPE_VARIABLE, stat.formatted("[{\"op\":\"lt\",\"value\":1}]")),
			"panels[0].display.thresholds[0]");
		String eleven = "[" + "{\"op\":\"lt\",\"value\":1,\"color\":\"red\"},".repeat(10) + "{\"op\":\"lt\",\"value\":1,\"color\":\"red\"}]";
		assertInvalid(document(TYPE_VARIABLE, stat.formatted(eleven)), "panels[0].display.thresholds");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY,
			"{\"columns\":{\"players\":{\"thresholds\":[{\"op\":\"lt\",\"value\":1,\"color\":\"pink\"}]}}}")),
			"panels[0].display.columns.players.thresholds[0].color");
	}

	private static String chartPanel(String type, String display) {
		return "{\"id\":\"p0\",\"title\":\"Orders\",\"type\":\"" + type + "\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":"
			+ PURCHASES + ",\"display\":" + display + "}";
	}

	@Test
	void acceptsAYAxisOnTimeSeriesAndBarPanels() throws Exception {
		for (String type : new String[] {"timeseries", "bar"}) {
			for (String axis : new String[] {"{\"min\":0,\"max\":100}", "{\"min\":-5.5}", "{\"max\":10}", "{}"}) {
				validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
					chartPanel(type, "{\"y_axis\":" + axis + "}"))));
			}
		}
	}

	@Test
	void acceptsALegendOnChartPanels() throws Exception {
		for (String type : new String[] {"timeseries", "bar"}) {
			for (String position : new String[] {"top", "bottom", "right", "hidden"}) {
				validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
					chartPanel(type, "{\"legend\":\"" + position + "\"}"))));
			}
		}
	}

	@Test
	void rejectsALegendOnStatsAndUnknownPositions() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, chartPanel("stat", "{\"legend\":\"top\"}")), "panels[0].display.legend");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"legend\":\"left\"}")),
			"panels[0].display.legend");
	}

	@Test
	void acceptsSmoothOnTimeSeriesPanels() throws Exception {
		validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"smooth\":true}"))));
	}

	@Test
	void rejectsSmoothOnOtherPanelsAndNonBooleans() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, chartPanel("bar", "{\"smooth\":true}")), "panels[0].display.smooth");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("stat", "{\"smooth\":true}")), "panels[0].display.smooth");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"smooth\":\"yes\"}")), "panels[0].display.smooth");
	}

	@Test
	void acceptsASeriesNameOnUngroupedChartPanels() throws Exception {
		for (String type : new String[] {"timeseries", "bar"}) {
			validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
				chartPanel(type, "{\"series_name\":\"Purchases\"}"))));
		}
	}

	@Test
	void rejectsASeriesNameWhereThereIsNoUngroupedSeries() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, chartPanel("stat", "{\"series_name\":\"Purchases\"}")),
			"panels[0].display.series_name");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"series_name\":\"\"}")),
			"panels[0].display.series_name");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"series_name\":\"" + "a".repeat(101) + "\"}")),
			"panels[0].display.series_name");
	}

	@Test
	void rejectsASeriesNameOnAGroupedPanel() throws Exception {
		String grouped = "{\"id\":\"p0\",\"title\":\"Orders\",\"type\":\"timeseries\",\"grid\":" + grid(0, 0, 12, 8)
			+ ",\"query\":{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"group_by\":[\"region\"]},"
			+ "\"display\":{\"series_name\":\"Purchases\"}}";
		assertInvalid(document(null, grouped), "panels[0].display.series_name", "group_by");
	}

	@Test
	void acceptsEveryReduceOnAStatPanel() throws Exception {
		for (String reduce : new String[] {"last", "first", "sum", "avg", "min", "max"}) {
			validator.validate(PROJECT, mapper.readTree(document(TYPE_VARIABLE,
				chartPanel("stat", "{\"reduce\":\"" + reduce + "\"}"))));
		}
	}

	@Test
	void rejectsABadReduceWithItsPath() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, chartPanel("stat", "{\"reduce\":\"median\"}")),
			"panels[0].display.reduce");
		for (String type : new String[] {"timeseries", "bar", "table"}) {
			assertInvalid(document(TYPE_VARIABLE, chartPanel(type, "{\"reduce\":\"sum\"}")),
				"panels[0].display.reduce");
		}
	}

	@Test
	void rejectsBadYAxisSettingsWithTheirPath() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"y_axis\":{\"min\":5,\"max\":5}}")),
			"panels[0].display.y_axis");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("bar", "{\"y_axis\":{\"min\":10,\"max\":1}}")),
			"panels[0].display.y_axis");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"y_axis\":{\"min\":\"a\"}}")),
			"panels[0].display.y_axis.min");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("timeseries", "{\"y_axis\":{\"top\":1}}")),
			"panels[0].display.y_axis");
		assertInvalid(document(TYPE_VARIABLE, chartPanel("stat", "{\"y_axis\":{\"min\":0}}")), "panels[0].display.y_axis");
	}

	@Test
	void rejectsDisplayColumnsTheQueryDoesNotHave() throws Exception {
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"columns\":{\"ghost\":{\"label\":\"Ghost\"}}}")),
			"panels[0].display.columns.ghost");
	}

	@Test
	void rowsCannotHaveDisplay() throws Exception {
		assertInvalid(document(null, "{\"id\":\"r1\",\"title\":\"Row\",\"type\":\"row\",\"grid\":" + grid(0, 0, 24, 1)
			+ ",\"display\":{}}"), "panels[0]");
	}

	private static String reducedStat(String query, String reduce) {
		return "{\"id\":\"p1\",\"title\":\"Total\",\"type\":\"stat\",\"grid\":" + grid(0, 0, 6, 4) + ",\"query\":" + query
			+ ",\"display\":{\"reduce\":\"" + reduce + "\"}}";
	}

	@Test
	void rejectsSumAndAvgOfBucketsThatCannotBeAddedUp() throws Exception {
		for (String aggregation : new String[] {"unique_actors", "avg", "p95", "latest", "min", "max"}) {
			for (String reduce : new String[] {"sum", "avg"}) {
				assertInvalid(document(null, reducedStat("{\"event_name\":\"purchase\",\"aggregation\":\"" + aggregation
					+ "\"}", reduce)), "panels[0].display.reduce", "count or sum", "metrics");
			}
		}
		String twoStage = "{\"event_name\":\"purchase\",\"aggregation\":\"sum\",\"inner\":{\"aggregation\":\"count\","
			+ "\"group_by\":[\"actor_id\"]}}";
		assertInvalid(document(null, reducedStat(twoStage, "sum")), "panels[0].display.reduce", "inner");
	}

	@Test
	void acceptsLastAndMaxOfATwoStageSnapshotTotal() throws Exception {
		String total = "{\"event_name\":\"server_world_storage_bytes\",\"aggregation\":\"sum\",\"interval\":\"1h\","
			+ "\"inner\":{\"group_by\":[\"world\"],\"aggregation\":\"latest\"}}";
		for (String reduce : new String[] {"last", "max"}) {
			validator.validate(PROJECT, mapper.readTree(document(null, reducedStat(total, reduce))));
		}
	}

	@Test
	void acceptsReducesThatAreRightForTheAggregation() throws Exception {
		for (String reduce : new String[] {"sum", "avg", "first", "last", "min", "max"}) {
			validator.validate(PROJECT, mapper.readTree(document(null, reducedStat(PURCHASES, reduce))));
		}
		for (String reduce : new String[] {"first", "last", "min", "max"}) {
			validator.validate(PROJECT, mapper.readTree(document(null,
				reducedStat("{\"event_name\":\"purchase\",\"aggregation\":\"unique_actors\"}", reduce))));
		}
		validator.validate(PROJECT, mapper.readTree(document(null, reducedStat(
			"{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"value\",\"aggregation\":\"unique_actors\"}]}", "sum"))));
	}

	@Test
	void ratePanelsNeedPerAndCannotBeSummed() throws Exception {
		String rate = "{\"event_name\":\"purchase\",\"aggregation\":\"rate\",\"per\":\"1m\",\"interval\":\"auto\",\"min_interval\":\"1m\"}";
		validator.validate(PROJECT, mapper.readTree(document(null, panel("p1", grid(0, 0, 12, 8), rate))));
		for (String reduce : new String[] {"avg", "first", "last", "min", "max"}) {
			validator.validate(PROJECT, mapper.readTree(document(null, reducedStat(rate, reduce))));
		}
		assertInvalid(document(null, reducedStat(rate, "sum")), "panels[0].display.reduce", "rate", "metrics");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"rate\"}")), "panels[0].query", "per is required");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"rate\",\"per\":\"2m\"}")), "panels[0]");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8),
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1m\",\"min_interval\":\"5m\"}")),
			"panels[0].query", "min_interval");
		validator.validate(PROJECT, mapper.readTree(document(null, statPanel(
			"{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"value\",\"aggregation\":\"rate\",\"per\":\"1m\"}]}"))));
	}

	private static String statPanel(String query) {
		return "{\"id\":\"p1\",\"title\":\"Total\",\"type\":\"stat\",\"grid\":" + grid(0, 0, 6, 4) + ",\"query\":" + query + "}";
	}

	private static ClickHouseProperties clickHouseProperties(String storagePolicy) {
		return TestProperties.clickHouse("http://localhost:8123", "default", "", "prism", storagePolicy);
	}

	private static List<String> panelIds(JsonNode definition) {
		return definition.path("panels").valueStream().map((panel) -> panel.path("id").asString()).toList();
	}

	@Test
	void theMetricsDashboardHasStoragePanelsOnlyWithAStoragePolicy() {
		JsonNode withoutPolicy = new BuiltinDashboards(mapper, clickHouseProperties("")).prismMetrics();
		JsonNode withPolicy = new BuiltinDashboards(mapper, clickHouseProperties("prism_tiered")).prismMetrics();

		assertThat(panelIds(withoutPolicy)).noneMatch((id) -> id.startsWith("tier"));
		assertThat(panelIds(withPolicy)).contains("tiered_storage", "tier_local_free", "tier_data", "tier_s3_read_errors");
		assertThat(validator.validate(PROJECT, withPolicy).schemaVersion()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void shippedDashboardsAreValidAtTheCurrentVersion() {
		BuiltinDashboards builtin = new BuiltinDashboards(mapper, clickHouseProperties(""));

		for (JsonNode definition : List.of(builtin.projectOverview(), builtin.prismMetrics(), builtin.starter())) {
			assertThat(definition.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
			assertThat(validator.validate(PROJECT, definition).schemaVersion()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
		}
	}

	@Test
	void shippedDashboardsLeaveNoBlankGapsInTheGrid() throws Exception {
		BuiltinDashboards builtin = new BuiltinDashboards(mapper, clickHouseProperties(""));
		JsonNode minecraft = mapper.readTree(Path.of("..", "clients", "minecraft", "examples", "minecraft-server", "dashboard.json").toFile()).path("definition");

		JsonNode tiered = new BuiltinDashboards(mapper, clickHouseProperties("prism_tiered")).prismMetrics();

		for (JsonNode definition : List.of(builtin.projectOverview(), builtin.prismMetrics(), tiered, minecraft)) {
			int sectionTop = -1;
			int sectionBottom = 0;
			int sectionArea = 0;
			for (JsonNode panel : definition.path("panels")) {
				JsonNode grid = panel.path("grid");
				if ("row".equals(panel.path("type").asString())) {
					assertThat(sectionArea).as("gap before row %s", panel.path("id").asString())
						.isEqualTo(sectionTop < 0 ? 0 : 24 * (sectionBottom - sectionTop));
					sectionTop = grid.path("y").asInt() + 1;
					sectionBottom = sectionTop;
					sectionArea = 0;
					continue;
				}
				sectionBottom = Math.max(sectionBottom, grid.path("y").asInt() + grid.path("h").asInt());
				sectionArea += grid.path("w").asInt() * grid.path("h").asInt();
			}
			assertThat(sectionArea).isEqualTo(24 * (sectionBottom - sectionTop));
		}
	}

	@Test
	void theMinecraftExampleDashboardIsValidAtTheCurrentVersion() throws Exception {
		JsonNode definition = mapper.readTree(Path.of("..", "clients", "minecraft", "examples", "minecraft-server", "dashboard.json").toFile()).path("definition");

		assertThat(validator.validate(PROJECT, definition).schemaVersion()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void acceptsUsageQueriesAndStatPanelsWithOneMetric() throws Exception {
		String usage = "{\"source\":\"usage\",\"aggregation\":\"sum\",\"property\":\"raw_bytes\",\"interval\":\"1d\"}";
		String statTable = "{\"filters\":[{\"property\":\"event_name\",\"op\":\"neq\",\"value\":\"\"}],"
			+ "\"metrics\":[{\"key\":\"actors\",\"aggregation\":\"unique_actors\"}]}";

		validator.validate(PROJECT, mapper.readTree(document(null, statPanel(usage), panel("p2", grid(6, 0, 6, 4), statTable)
			.replace("\"timeseries\"", "\"stat\""))));
	}

	@Test
	void acceptsSecondIntervalsWithinTheBucketCap() throws Exception {
		String query = "{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1s\"}";
		validator.validate(PROJECT, mapper.readTree(document(null, panel("p1", grid(0, 0, 12, 8), query))));
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), query.replace("\"1s\"", "\"7s\""))),
			"panels[0].query", "interval");
	}

	@Test
	void rejectsUsageQueriesThatBreakTheirLimits() throws Exception {
		String base = "\"source\":\"usage\",\"aggregation\":\"sum\",\"property\":\"events\"";
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{" + base + ",\"interval\":\"1h\"}")),
			"panels[0].query", "interval");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{" + base + ",\"group_by\":[\"actor_id\"]}")),
			"panels[0].query", "group_by");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{" + base + ",\"event_name\":\"x\"}")),
			"panels[0].query", "event_name");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{\"source\":\"usage\",\"aggregation\":\"count\"}")),
			"panels[0].query", "sum");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), "{\"source\":\"other\",\"aggregation\":\"count\"}")),
			"panels[0].query.source");
	}

	@Test
	void aTimeSeriesPanelCanHaveMetrics() throws Exception {
		String events = "{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"orders\",\"aggregation\":\"count\"},"
			+ "{\"key\":\"p95\",\"aggregation\":\"p95\",\"property\":\"duration\"}]}";
		validator.validate(PROJECT, mapper.readTree(document(null, panel("p1", grid(0, 0, 12, 8), events))));
	}

	@Test
	void aTimeSeriesPanelRejectsBadMetrics() throws Exception {
		String both = "{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"metrics\":[{\"key\":\"orders\",\"aggregation\":\"count\"}]}";
		String repeated = "{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"a\",\"aggregation\":\"count\"},"
			+ "{\"key\":\"a\",\"aggregation\":\"unique_actors\"}]}";
		String usage = "{\"source\":\"usage\",\"property\":\"events\","
			+ "\"metrics\":[{\"key\":\"a\",\"aggregation\":\"sum\"}]}";
		String tooMany = "{\"event_name\":\"purchase\",\"metrics\":[" + String.join(",", java.util.Collections.nCopies(9,
			"{\"key\":\"a\",\"aggregation\":\"count\"}")) + "]}";

		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), both)), "panels[0].query");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), repeated)), "panels[0].query", "used twice");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), usage)), "panels[0].query.metrics", "usage");
		assertInvalid(document(null, panel("p1", grid(0, 0, 12, 8), tooMany)), "panels[0].query");
	}

	@Test
	void aStatPanelTakesOneMetricAndNoGroupBy() throws Exception {
		String two = "{\"event_name\":\"x\",\"metrics\":[{\"key\":\"a\",\"aggregation\":\"count\"},"
			+ "{\"key\":\"b\",\"aggregation\":\"unique_actors\"}]}";
		String grouped = "{\"event_name\":\"x\",\"group_by\":[\"a\"],\"metrics\":[{\"key\":\"n\",\"aggregation\":\"count\"}]}";

		assertInvalid(document(null, statPanel(two)), "panels[0].query.metrics", "exactly one metric");
		assertInvalid(document(null, statPanel(grouped)), "panels[0].query.metrics", "no group_by");
	}

	private static final String PIE_QUERY = "{\"event_name\":\"purchase\",\"group_by\":[\"plan\"],"
		+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}]}";

	private static String piePanel(String query, String display) {
		return "{\"id\":\"p0\",\"title\":\"Share\",\"type\":\"pie\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":" + query
			+ (display == null ? "" : ",\"display\":" + display) + "}";
	}

	@Test
	void acceptsAPieWithEveryOption() throws Exception {
		validator.validate(PROJECT, mapper.readTree(document(null, piePanel(PIE_QUERY, null))));
		validator.validate(PROJECT, mapper.readTree(document(null, piePanel(PIE_QUERY,
			"{\"donut\":false,\"legend\":\"right\",\"show_values\":\"both\",\"max_slices\":5,\"format\":\"bytes\","
				+ "\"value_format\":\"humanize\",\"value_labels\":{\"pro\":\"Pro plan\"}}"))));
	}

	@Test
	void aPieNeedsExactlyOneGroupByAndExactlyOneMetric() throws Exception {
		assertInvalid(document(null, piePanel("{\"event_name\":\"purchase\","
			+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}]}", null)),
			"panels[0].query.group_by", "exactly one");
		assertInvalid(document(null, piePanel(PIE_QUERY.replace("[\"plan\"]", "[\"plan\",\"region\"]"), null)),
			"panels[0].query.group_by", "exactly one");
		assertInvalid(document(null, piePanel(PIE_QUERY.replace("[{", "[{\"key\":\"other\",\"aggregation\":\"sum\"},{"), null)),
			"panels[0].query.metrics", "exactly one metric");
	}

	@Test
	void aPieRejectsTheOldBucketedQuery() throws Exception {
		assertInvalid(document(null, piePanel("{\"event_name\":\"purchase\",\"aggregation\":\"count\","
			+ "\"group_by\":[\"plan\"]}", null)), "panels[0].query.metrics", "exactly one metric");
		assertInvalid(document(null, piePanel(PIE_QUERY.replace("{\"event_name", "{\"aggregation\":\"count\",\"event_name"), null)),
			"panels[0].query", "aggregation");
		assertInvalid(document(null, piePanel(PIE_QUERY.replace("{\"event_name", "{\"interval\":\"1h\",\"event_name"), null)),
			"panels[0].query", "interval");
	}

	@Test
	void aPieAcceptsUniqueActorsOrderAndLimit() throws Exception {
		validator.validate(PROJECT, mapper.readTree(document(null, piePanel("{\"event_name\":\"purchase\","
			+ "\"group_by\":[\"plan\"],\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"}],"
			+ "\"order_by\":{\"by\":\"players\",\"direction\":\"asc\"},\"limit\":5}", null))));
	}

	@Test
	void rejectsBadPieOptionsWithTheirPath() throws Exception {
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"legend\":\"left\"}")), "panels[0].display.legend");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"show_values\":\"none\"}")), "panels[0].display.show_values");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"max_slices\":1}")), "panels[0].display.max_slices");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"max_slices\":21}")), "panels[0].display.max_slices");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"donut\":\"yes\"}")), "panels[0].display.donut");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"y_axis\":{\"min\":0}}")), "panels[0].display.y_axis");
	}

	@Test
	void pieOptionsAreOnlyForPiePanels() throws Exception {
		assertInvalid(document(null, chartPanel("bar", "{\"donut\":true}")), "panels[0].display.donut", "only pie");
		assertInvalid(document(TYPE_VARIABLE, tablePanel(TABLE_QUERY, "{\"max_slices\":5}")),
			"panels[0].display.max_slices", "only pie");
	}

	@Test
	void collectsEveryProblemInsteadOfStoppingAtTheFirst() throws Exception {
		JsonNode definition = mapper.readTree(document(null, panel("a", grid(20, 0, 8, 4), PURCHASES),
			panel("a", grid(0, 4, 8, 4), PURCHASES), panel("c", grid(0, 8, 8, 4), "{\"aggregation\":\"count\"}")));

		List<DashboardProblem> problems = validator.collectProblems(PROJECT, definition);

		assertThat(problems).hasSizeGreaterThanOrEqualTo(3);
		assertThat(problems).extracting(DashboardProblem::path).contains("panels[0].grid", "panels[1].id");
		assertThat(problems).allSatisfy((problem) -> assertThat(problem.reason()).isNotBlank());
		assertThatThrownBy(() -> validator.validate(PROJECT, definition)).isInstanceOf(ApiException.class);
	}

	@Test
	void collectsNothingForAValidDefinition() throws Exception {
		JsonNode definition = mapper.readTree(document(null, panel("a", grid(0, 0, 12, 4), PURCHASES)));

		assertThat(validator.collectProblems(PROJECT, definition)).isEmpty();
	}

	private static final String HEATMAP_QUERY = "{\"source\":\"metrics\",\"metric\":\"http_latency_ms\",\"value_buckets\":40,"
		+ "\"interval\":\"5m\"}";

	private static String heatmapPanel(String query, String display) {
		return "{\"id\":\"p0\",\"title\":\"Latency\",\"type\":\"heatmap\",\"grid\":" + grid(0, 0, 12, 8) + ",\"query\":" + query
			+ (display == null ? "" : ",\"display\":" + display) + "}";
	}

	@Test
	void acceptsAHeatmapWithItsOptions() throws Exception {
		validator.validate(PROJECT, mapper.readTree(document(null, heatmapPanel(HEATMAP_QUERY, null))));
		validator.validate(PROJECT, mapper.readTree(document(null, heatmapPanel(HEATMAP_QUERY,
			"{\"format\":\"milliseconds\",\"decimals\":1,\"color_scale\":\"orange\"}"))));
	}

	@Test
	void aHeatmapNeedsTheMetricsSourceAndValueBuckets() throws Exception {
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("\"source\":\"metrics\",", ""), null)),
			"panels[0].query", "metric");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("\"value_buckets\":40,", ""), null)),
			"panels[0].query.value_buckets", "needs value_buckets");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("40", "1"), null)),
			"panels[0].query.value_buckets");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("40", "101"), null)),
			"panels[0].query", "value_buckets");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("{", "{\"aggregation\":\"p95\","), null)),
			"panels[0].query", "value_buckets");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY.replace("{", "{\"group_by\":[\"route\"],"), null)),
			"panels[0].query", "value_buckets");
	}

	@Test
	void valueBucketsAndColorScaleBelongToHeatmapsOnly() throws Exception {
		assertInvalid(document(null, piePanel(PIE_QUERY.replace("{\"event_name", "{\"value_buckets\":40,\"event_name"), null)),
			"panels[0].query");
		assertInvalid(document(null, piePanel(PIE_QUERY, "{\"color_scale\":\"red\"}")),
			"panels[0].display.color_scale", "only heatmap panels");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY, "{\"color_scale\":\"pink\"}")),
			"panels[0].display.color_scale");
		assertInvalid(document(null, heatmapPanel(HEATMAP_QUERY, "{\"legend\":\"top\"}")), "panels[0].display.legend");
	}
}
