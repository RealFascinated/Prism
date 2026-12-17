package cc.fascinated.prism.analytics.dashboard.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DashboardMigratorTests {

	private final JsonMapper mapper = JsonMapper.builder().build();
	private final DashboardMigrator migrator = new DashboardMigrator(List.of(new ColumnFormatMigration(), new StatReduceMigration(),
		new QuerySourceMigration(), new SubMinuteIntervalMigration(), new PiePanelMigration(), new PieMetricMigration(),
		new CanonicalDefaultsMigration(), new StatWholeRangeMigration(),
		new SeriesNameMigration(), new ValueFormatMigration(), new RateAggregationMigration(), new MetricsSourceMigration(),
		new LegendPositionMigration(), new SmoothLinesMigration(), new TimeSeriesMetricsMigration(), new HeatmapPanelMigration(),
		new DisplayFormatsMigration(), new SharedCrosshairMigration(), new TypedEventMigration()));

	private ObjectNode versionOne(String columns) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":1,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"table\",\"display\":{\"columns\":" + columns + "}},"
			+ "{\"id\":\"p2\",\"type\":\"row\"}]}");
	}

	private ObjectNode columns(ObjectNode document) {
		return (ObjectNode) document.path("panels").get(0).path("display").path("columns");
	}

	@Test
	void schemaConstantMatchesTheCurrentVersion() throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			assertThat(mapper.readTree(stream).path("properties").path("schema_version").path("const").asInt())
				.isEqualTo(DashboardMigrator.CURRENT_VERSION);
		}
	}

	@Test
	void currentVersionIsTwentyForTheActorsSource() {
		assertThat(DashboardMigrator.CURRENT_VERSION).isEqualTo(20);
	}

	@Test
	void unitBecomesTheClosestFormat() {
		ObjectNode document = versionOne("{\"a\":{\"unit\":\"%\"},\"b\":{\"unit\":\"ms\",\"scale\":1},"
			+ "\"c\":{\"unit\":\"bytes\",\"label\":\"Size\"}}");

		migrator.migrate(document, 1);

		assertThat(columns(document).path("a").toString()).isEqualTo("{\"format\":\"percent\"}");
		assertThat(columns(document).path("b").toString()).isEqualTo("{\"format\":\"milliseconds\"}");
		assertThat(columns(document).path("c").toString()).isEqualTo("{\"label\":\"Size\",\"format\":\"bytes\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void scaledOrUnknownUnitsAreDroppedAndTheValueStaysRaw() {
		ObjectNode document = versionOne("{\"a\":{\"unit\":\"min\",\"scale\":0.0000166},\"b\":{\"unit\":\"lightyears\"},"
			+ "\"c\":{\"scale\":2}}");

		migrator.migrate(document, 1);

		assertThat(columns(document).path("a").isEmpty()).isTrue();
		assertThat(columns(document).path("b").isEmpty()).isTrue();
		assertThat(columns(document).path("c").isEmpty()).isTrue();
	}

	@Test
	void anExistingFormatWins() {
		ObjectNode document = versionOne("{\"a\":{\"unit\":\"%\",\"format\":\"number\"}}");

		migrator.migrate(document, 1);

		assertThat(columns(document).path("a").toString()).isEqualTo("{\"format\":\"number\"}");
	}

	@Test
	void documentsWithoutColumnsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree(
			"{\"schema_version\":1,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p1\"}]}");

		migrator.migrate(document, 1);

		assertThat(document.toString()).isEqualTo(
			"{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p1\","
				+ "\"display\":{\"format\":\"number\"}}],\"refresh\":\"off\"}");
	}

	private ObjectNode versionTwo(String panels) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":2,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":" + panels + "}");
	}

	private String reduceOf(ObjectNode document, int index) {
		return document.path("panels").get(index).path("display").path("reduce").asString();
	}

	@Test
	void statPanelsKeepTheValueTheOldRuleShowed() {
		ObjectNode document = versionTwo("[{\"id\":\"a\",\"type\":\"stat\",\"query\":{\"aggregation\":\"count\"}},"
			+ "{\"id\":\"b\",\"type\":\"stat\",\"query\":{\"aggregation\":\"avg\"},\"display\":{\"format\":\"percent\"}},"
			+ "{\"id\":\"c\",\"type\":\"stat\",\"query\":{\"aggregation\":\"sum\",\"inner\":{\"group_by\":[\"server\"],"
			+ "\"aggregation\":\"latest\"}}},"
			+ "{\"id\":\"d\",\"type\":\"stat\",\"query\":{\"aggregation\":\"sum\",\"inner\":{\"group_by\":[\"server\"],"
			+ "\"aggregation\":\"max\"}}},"
			+ "{\"id\":\"e\",\"type\":\"stat\",\"query\":{\"aggregation\":\"p95\"}},"
			+ "{\"id\":\"f\",\"type\":\"stat\",\"query\":{\"aggregation\":\"latest\"},\"display\":{\"reduce\":\"first\"}},"
			+ "{\"id\":\"g\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\"}}]");

		migrator.migrate(document, 2);

		assertThat(reduceOf(document, 0)).isEqualTo("sum");
		assertThat(reduceOf(document, 1)).isEqualTo("avg");
		assertThat(document.path("panels").get(1).path("display").path("format").asString()).isEqualTo("percent");
		assertThat(reduceOf(document, 2)).isEqualTo("last");
		assertThat(reduceOf(document, 3)).isEqualTo("max");
		assertThat(reduceOf(document, 4)).isEqualTo("avg");
		assertThat(reduceOf(document, 5)).isEqualTo("first");
		assertThat(document.path("panels").get(6).path("display").toString()).isEqualTo("{\"format\":\"number\",\"legend\":\"top\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void versionThreeDocumentsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":3,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"stat\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 3);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"stat\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\","
			+ "\"source\":\"events\"},\"display\":{\"format\":\"number\",\"reduce\":\"last\"}}],\"refresh\":\"off\"}");
	}

	@Test
	void versionFourDocumentsKeepTheirQueries() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":4,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"line\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\",\"interval\":\"1m\"}}]}");

		migrator.migrate(document, 4);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo(
			"{\"event_name\":\"x\",\"aggregation\":\"count\",\"interval\":\"1m\",\"source\":\"events\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void versionFiveDocumentsKeepTheirQueries() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":5,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"table\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 5);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo(
			"{\"event_name\":\"x\",\"aggregation\":\"count\",\"source\":\"events\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	private ObjectNode versionSixPie(String query, String display) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"pie\",\"query\":" + query + display + "}]}");
	}

	@Test
	void aPieAggregationBecomesTheValueMetric() {
		ObjectNode document = versionSixPie("{\"event_name\":\"player_join\",\"aggregation\":\"unique_actors\","
			+ "\"interval\":\"1h\",\"group_by\":[\"version\"],\"filters\":[{\"property\":\"a\",\"op\":\"eq\",\"value\":\"b\"}]}",
			",\"display\":{\"donut\":false}");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).toString()).isEqualTo("{\"id\":\"p1\",\"type\":\"pie\",\"query\":"
			+ "{\"event_name\":\"player_join\",\"group_by\":[\"version\"],\"filters\":[{\"property\":\"a\",\"op\":\"eq\","
			+ "\"value\":\"b\"}],\"metrics\":[{\"key\":\"value\",\"aggregation\":\"unique_actors\"}],"
			+ "\"source\":\"events\"},\"display\":{\"donut\":false,\"format\":\"number\",\"legend\":\"bottom\","
			+ "\"max_slices\":8}}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void aPieKeepsItsProperty() {
		ObjectNode document = versionSixPie("{\"event_name\":\"purchase\",\"aggregation\":\"sum\",\"property\":\"amount\","
			+ "\"group_by\":[\"country\"]}", "");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo("{\"event_name\":\"purchase\","
			+ "\"group_by\":[\"country\"],\"metrics\":[{\"key\":\"value\",\"aggregation\":\"sum\",\"property\":\"amount\"}],"
			+ "\"source\":\"events\"}");
	}

	@Test
	void aPieSumOfAnInnerAggregationUsesTheInnerOne() {
		ObjectNode document = versionSixPie("{\"event_name\":\"purchase\",\"aggregation\":\"sum\","
			+ "\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"count\"},\"group_by\":[\"country\"]}", "");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo("{\"event_name\":\"purchase\","
			+ "\"group_by\":[\"country\"],\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}],"
			+ "\"source\":\"events\"}");
	}

	@Test
	void aPieWithSeveralGroupsKeepsTheFirst() {
		ObjectNode document = versionSixPie("{\"event_name\":\"x\",\"aggregation\":\"count\",\"group_by\":[\"a\",\"b\"]}", "");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).path("query").path("group_by").toString()).isEqualTo("[\"a\"]");
	}

	@Test
	void aPieWithoutAGroupBecomesAStat() {
		ObjectNode document = versionSixPie("{\"event_name\":\"x\",\"aggregation\":\"count\"}",
			",\"display\":{\"donut\":true,\"max_slices\":5,\"format\":\"number\"}");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).toString()).isEqualTo("{\"id\":\"p1\",\"type\":\"stat\",\"query\":"
			+ "{\"event_name\":\"x\",\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}],\"source\":\"events\"},"
			+ "\"display\":{\"format\":\"number\",\"reduce\":\"last\"}}");
	}

	@Test
	void aPieWithoutAnAggregationAndWithoutAGroupStillBecomesAStat() {
		ObjectNode document = versionSixPie("{\"event_name\":\"x\"}",
			",\"display\":{\"donut\":true,\"max_slices\":5,\"legend\":\"right\",\"show_values\":true,\"format\":\"number\"}");

		new PieMetricMigration().apply(document);

		assertThat(document.path("panels").get(0).toString())
			.isEqualTo("{\"id\":\"p1\",\"type\":\"stat\",\"query\":{\"event_name\":\"x\"},\"display\":{\"format\":\"number\"}}");
	}

	@Test
	void aPieWithoutAnAggregationStillKeepsOnlyTheFirstGroup() {
		ObjectNode document = versionSixPie("{\"event_name\":\"x\",\"group_by\":[\"a\",\"b\"]}", "");

		new PieMetricMigration().apply(document);

		assertThat(document.path("panels").get(0).toString())
			.isEqualTo("{\"id\":\"p1\",\"type\":\"pie\",\"query\":{\"event_name\":\"x\",\"group_by\":[\"a\"]}}");
	}

	@Test
	void otherPanelsAreNotTouchedByThePieStep() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"bar\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\",\"group_by\":[\"a\"]}}]}");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo(
			"{\"event_name\":\"x\",\"aggregation\":\"count\",\"group_by\":[\"a\"],\"source\":\"events\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void theCurrentVersionIsTwentyAndAnActorsPanelIsLeftAlone() {
		assertThat(DashboardMigrator.CURRENT_VERSION).isEqualTo(20);
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":20,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"a\",\"type\":\"stat\",\"query\":{\"source\":\"actors\",\"aggregation\":\"dau\","
			+ "\"actor_kind\":\"generic\",\"interval\":\"1d\"}}]}");
		String before = document.toString();

		migrator.migrate(document, DashboardMigrator.CURRENT_VERSION);

		assertThat(document.toString()).isEqualTo(before);
	}

	@Test
	void aCurrentDocumentIsLeftAlone() {
		ObjectNode document = versionOne("{\"a\":{\"unit\":\"%\"}}");
		String before = document.toString();

		migrator.migrate(document, DashboardMigrator.CURRENT_VERSION);

		assertThat(document.toString()).isEqualTo(before);
	}

	@Test
	void rejectsUnknownVersions() {
		assertThatThrownBy(() -> migrator.migrate(versionOne("{}"), 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> migrator.migrate(versionOne("{}"), DashboardMigrator.CURRENT_VERSION + 1)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aMissingStepFailsConstruction() {
		assertThatThrownBy(() -> new DashboardMigrator(List.of())).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void versionSevenDocumentsGetEverySchemaDefault() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":7,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"r\",\"type\":\"row\",\"title\":\"Row\"},"
			+ "{\"id\":\"t\",\"type\":\"table\",\"query\":{\"metrics\":[{\"key\":\"n\",\"aggregation\":\"count\"}],"
			+ "\"group_by\":[\"a\"]},\"display\":{\"decimals\":1}}]}");

		migrator.migrate(document, 7);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"r\",\"type\":\"row\",\"title\":\"Row\",\"collapsed\":false},"
			+ "{\"id\":\"t\",\"type\":\"table\",\"query\":{\"metrics\":[{\"key\":\"n\",\"aggregation\":\"count\"}],"
			+ "\"group_by\":[\"a\"],\"source\":\"events\",\"order_by\":{\"by\":\"n\",\"direction\":\"desc\"}},"
			+ "\"display\":{\"decimals\":1,\"format\":\"number\"}}],\"refresh\":\"off\"}");
	}

	@Test
	void statsThatSumOrAverageNonAdditiveBucketsBecomeWholeRangeMetrics() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":8,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":["
			+ "{\"id\":\"u\",\"type\":\"stat\",\"query\":{\"event_name\":\"e\",\"aggregation\":\"unique_actors\",\"interval\":\"1h\"},"
			+ "\"display\":{\"reduce\":\"sum\"}},"
			+ "{\"id\":\"p\",\"type\":\"stat\",\"query\":{\"event_name\":\"e\",\"aggregation\":\"p95\",\"property\":\"ms\"},"
			+ "\"display\":{\"reduce\":\"avg\"}},"
			+ "{\"id\":\"i\",\"type\":\"stat\",\"query\":{\"event_name\":\"e\",\"aggregation\":\"sum\","
			+ "\"inner\":{\"aggregation\":\"unique\",\"property\":\"k\",\"group_by\":[\"actor_id\"]}},\"display\":{\"reduce\":\"sum\"}},"
			+ "{\"id\":\"c\",\"type\":\"stat\",\"query\":{\"event_name\":\"e\",\"aggregation\":\"count\"},\"display\":{\"reduce\":\"sum\"}},"
			+ "{\"id\":\"l\",\"type\":\"stat\",\"query\":{\"event_name\":\"e\",\"aggregation\":\"unique_actors\"},"
			+ "\"display\":{\"reduce\":\"last\"}}]}");

		migrator.migrate(document, 8);

		assertThat(document.path("panels").get(0).path("query").toString())
			.isEqualTo("{\"event_name\":\"e\",\"metrics\":[{\"key\":\"value\",\"aggregation\":\"unique_actors\"}],"
				+ "\"source\":\"events\"}");
		assertThat(document.path("panels").get(1).path("query").path("metrics").toString())
			.isEqualTo("[{\"key\":\"value\",\"aggregation\":\"p95\",\"property\":\"ms\"}]");
		assertThat(document.path("panels").get(2).path("query").toString()).doesNotContain("inner").contains(
			"[{\"key\":\"value\",\"aggregation\":\"unique\",\"property\":\"k\"}]");
		assertThat(document.path("panels").get(3).path("query").has("metrics")).isFalse();
		assertThat(document.path("panels").get(4).path("query").has("metrics")).isFalse();
		assertThat(document.path("panels").get(0).path("display").path("reduce").asString()).isEqualTo("sum");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void versionNineDocumentsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":9,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"display\":{\"format\":\"number\"}}]}");

		migrator.migrate(document, 9);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"display\":{\"format\":\"number\",\"legend\":\"top\"}}],"
			+ "\"refresh\":\"off\"}");
	}

	@Test
	void versionTenDocumentsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":10,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"display\":{\"format\":\"bytes\"}}]}");

		migrator.migrate(document, 10);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"display\":{\"format\":\"bytes\",\"legend\":\"top\"}}],"
			+ "\"refresh\":\"off\"}");
	}

	@Test
	void versionElevenDocumentsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":11,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\",\"interval\":\"auto\"}}]}");

		migrator.migrate(document, 11);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\",\"interval\":\"auto\",\"source\":\"events\"},\"display\":{\"format\":\"number\",\"legend\":\"top\"}}],\"refresh\":\"off\"}");
	}

	@Test
	void versionTwelveDocumentsGetTheDefaults() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":12,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\",\"interval\":\"auto\"}}]}");

		migrator.migrate(document, 12);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\",\"interval\":\"auto\",\"source\":\"events\"},\"display\":{\"format\":\"number\",\"legend\":\"top\"}}],\"refresh\":\"off\"}");
	}

	@Test
	void timeSeriesAndBarPanelsGetATopLegendAndPiesKeepTheirs() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":13,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"refresh\":\"off\",\"shared_crosshair\":false,\"panels\":["
			+ "{\"id\":\"t\",\"type\":\"timeseries\",\"display\":{\"format\":\"number\"}},"
			+ "{\"id\":\"b\",\"type\":\"bar\",\"display\":{\"format\":\"number\"}},"
			+ "{\"id\":\"p\",\"type\":\"pie\",\"display\":{\"format\":\"number\",\"legend\":\"right\",\"donut\":true,\"max_slices\":8}}]}");

		migrator.migrate(document, 13);

		assertThat(document.path("panels").get(0).path("display").path("legend").asString()).isEqualTo("top");
		assertThat(document.path("panels").get(1).path("display").path("legend").asString()).isEqualTo("top");
		assertThat(document.path("panels").get(2).path("display").path("legend").asString()).isEqualTo("right");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void smoothLinesStepKeepsOlderDocumentsUnchanged() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":14,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"t\",\"type\":\"timeseries\",\"display\":{\"format\":\"number\",\"legend\":\"top\"}}]}");

		migrator.migrate(document, 14);

		assertThat(document.path("panels").get(0).path("display").toString()).isEqualTo("{\"format\":\"number\",\"legend\":\"top\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void timeSeriesMetricsStepKeepsOlderDocumentsUnchanged() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":15,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"t\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 15);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo("{\"aggregation\":\"count\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void heatmapStepKeepsOlderDocumentsUnchanged() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":16,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"t\",\"type\":\"timeseries\",\"query\":{\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 16);

		assertThat(document.path("panels").get(0).path("query").toString()).isEqualTo("{\"aggregation\":\"count\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void displayFormatsStepKeepsOlderDocumentsUnchanged() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":17,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"t\",\"type\":\"timeseries\",\"display\":{\"format\":\"number\"}}]}");

		migrator.migrate(document, 17);

		assertThat(document.path("panels").get(0).path("display").toString()).isEqualTo("{\"format\":\"number\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void sharedCrosshairIsRemoved() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":18,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"refresh\":\"off\",\"shared_crosshair\":true,\"panels\":[]}");

		migrator.migrate(document, 18);

		assertThat(document.has("shared_crosshair")).isFalse();
		assertThat(document.path("refresh").asString()).isEqualTo("off");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	@Test
	void sharedCrosshairStepKeepsDocumentsWithoutItUnchanged() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":18,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"refresh\":\"off\",\"panels\":[]}");

		migrator.migrate(document, 18);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION
			+ ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"refresh\":\"off\",\"panels\":[]}");
	}
}
