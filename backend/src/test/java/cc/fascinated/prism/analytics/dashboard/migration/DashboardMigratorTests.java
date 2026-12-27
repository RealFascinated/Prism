package cc.fascinated.prism.analytics.dashboard.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.step.ActorsOrderByMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.CanonicalDefaultsMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.ColumnFormatMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.DisplayFormatsMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.GenericKindMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.HeatmapPanelMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.LegendPositionMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.MetricsSourceMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.PieMetricMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.PiePanelMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.QuerySourceMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.RateAggregationMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.SeriesNameMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.SharedCrosshairMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.SmoothLinesMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.StatReduceMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.StatWholeRangeMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.SubMinuteIntervalMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.TimeSeriesMetricsMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.TypedEventMigration;
import cc.fascinated.prism.analytics.dashboard.migration.step.ValueFormatMigration;

class DashboardMigratorTests {

	private final JsonMapper mapper = JsonMapper.builder().build();
	private final DashboardMigrator migrator = new DashboardMigrator(List.of(new ColumnFormatMigration(), new StatReduceMigration(),
		new QuerySourceMigration(), new SubMinuteIntervalMigration(), new PiePanelMigration(), new PieMetricMigration(),
		new CanonicalDefaultsMigration(), new StatWholeRangeMigration(),
		new SeriesNameMigration(), new ValueFormatMigration(), new RateAggregationMigration(), new MetricsSourceMigration(),
		new LegendPositionMigration(), new SmoothLinesMigration(), new TimeSeriesMetricsMigration(), new HeatmapPanelMigration(),
		new DisplayFormatsMigration(), new SharedCrosshairMigration(), new TypedEventMigration(), new GenericKindMigration(),
		new ActorsOrderByMigration()));

	static Stream<Arguments> versionOneColumns() {
		return Stream.of(
			Arguments.of("{\"a\":{\"unit\":\"%\"},\"b\":{\"unit\":\"ms\",\"scale\":1},\"c\":{\"unit\":\"bytes\",\"label\":\"Size\"}}",
				"{\"a\":{\"format\":\"percent\"},\"b\":{\"format\":\"milliseconds\"},\"c\":{\"label\":\"Size\",\"format\":\"bytes\"}}"),
			Arguments.of("{\"a\":{\"unit\":\"min\",\"scale\":0.0000166},\"b\":{\"unit\":\"lightyears\"},\"c\":{\"scale\":2}}",
				"{\"a\":{},\"b\":{},\"c\":{}}"),
			Arguments.of("{\"a\":{\"unit\":\"%\",\"format\":\"number\"}}", "{\"a\":{\"format\":\"number\"}}"));
	}

	static Stream<Arguments> pieQueriesKeepOneValueMetricAndTheFirstGroup() {
		return Stream.of(
			Arguments.of("{\"event_name\":\"purchase\",\"aggregation\":\"sum\",\"property\":\"amount\","
					+ "\"group_by\":[\"country\"]}",
				"{\"event_name\":\"purchase\",\"group_by\":[\"country\"],"
					+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"sum\",\"property\":\"amount\"}],\"source\":\"events\"}"),
			Arguments.of("{\"event_name\":\"purchase\",\"aggregation\":\"sum\","
					+ "\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"count\"},\"group_by\":[\"country\"]}",
				"{\"event_name\":\"purchase\",\"group_by\":[\"country\"],"
					+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}],\"source\":\"events\"}"),
			Arguments.of("{\"event_name\":\"x\",\"aggregation\":\"count\",\"group_by\":[\"a\",\"b\"]}",
				"{\"event_name\":\"x\",\"group_by\":[\"a\"],"
					+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"count\"}],\"source\":\"events\"}"));
	}

	private ObjectNode versionOne(String columns) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":1,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"table\",\"display\":{\"columns\":" + columns + "}},"
			+ "{\"id\":\"p2\",\"type\":\"row\"}]}");
	}

	private ObjectNode columns(ObjectNode document) {
		return (ObjectNode) document.path("panels").get(0).path("display").path("columns");
	}

	@ParameterizedTest
	@MethodSource("versionOneColumns")
	void columnUnitsBecomeFormats(String inputColumns, String expectedColumns) {
		ObjectNode document = versionOne(inputColumns);

		migrator.migrate(document, 1);

		assertThat(columns(document)).isEqualTo(mapper.readTree(expectedColumns));
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}

	private ObjectNode versionTwo(String panels) {
		return (ObjectNode) mapper.readTree("{\"schema_version\":2,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":" + panels + "}");
	}

	@Test
	void statPanelWithAnUnknownAggregationFailsTheMigrationInsteadOfGuessingAReduce() {
		ObjectNode document = versionTwo("[{\"id\":\"a\",\"type\":\"stat\",\"query\":{\"aggregation\":\"mystery\"}}]");

		assertThatThrownBy(() -> migrator.migrate(document, 2)).isInstanceOf(IllegalStateException.class);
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
		assertThat(document.path("panels").get(6).path("display").has("reduce")).isFalse();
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

	@ParameterizedTest
	@MethodSource("pieQueriesKeepOneValueMetricAndTheFirstGroup")
	void pieQueriesKeepOneValueMetricAndTheFirstGroup(String query, String expectedQuery) {
		ObjectNode document = versionSixPie(query, "");

		migrator.migrate(document, 6);

		assertThat(document.path("panels").get(0).path("query")).isEqualTo(mapper.readTree(expectedQuery));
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
	void currentDocumentIsLeftAlone() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":22,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"a\",\"type\":\"stat\",\"query\":{\"source\":\"actors\",\"aggregation\":\"dau\","
			+ "\"actor_kind\":\"actor\",\"interval\":\"1d\"}}]}");
		String before = document.toString();

		migrator.migrate(document, DashboardMigrator.CURRENT_VERSION);

		assertThat(document.toString()).isEqualTo(before);
	}

	@Test
	void regressionActorsQueriesLoseTheOrderByTheyCannotUse() {
		String order = "\"order_by\":{\"by\":\"n\",\"direction\":\"desc\"}";
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":21,\"panels\":["
			+ "{\"query\":{\"source\":\"actors\"," + order + "}},"
			+ "{\"query\":{\"source\":\"events\"," + order + "}}]}");

		migrator.migrate(document, 21);

		assertThat(document.path("panels").get(0).path("query").has("order_by")).isFalse();
		assertThat(document.path("panels").get(1).path("query").has("order_by")).isTrue();
	}

	@Test
	void rejectsUnknownVersions() {
		assertThatThrownBy(() -> migrator.migrate(versionOne("{}"), 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> migrator.migrate(versionOne("{}"), DashboardMigrator.CURRENT_VERSION + 1)).isInstanceOf(IllegalArgumentException.class);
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
	void sharedCrosshairIsRemoved() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":18,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"refresh\":\"off\",\"shared_crosshair\":true,\"panels\":[]}");

		migrator.migrate(document, 18);

		assertThat(document.has("shared_crosshair")).isFalse();
		assertThat(document.path("refresh").asString()).isEqualTo("off");
		assertThat(document.path("schema_version").asInt()).isEqualTo(DashboardMigrator.CURRENT_VERSION);
	}
}
