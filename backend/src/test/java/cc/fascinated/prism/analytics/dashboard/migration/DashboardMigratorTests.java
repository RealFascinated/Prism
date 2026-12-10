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
		new QuerySourceMigration(), new SubMinuteIntervalMigration(), new PiePanelMigration()));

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
	void unitBecomesTheClosestFormat() {
		ObjectNode document = versionOne("{\"a\":{\"unit\":\"%\"},\"b\":{\"unit\":\"ms\",\"scale\":1},"
			+ "\"c\":{\"unit\":\"bytes\",\"label\":\"Size\"}}");

		migrator.migrate(document, 1);

		assertThat(columns(document).path("a").toString()).isEqualTo("{\"format\":\"percent\"}");
		assertThat(columns(document).path("b").toString()).isEqualTo("{\"format\":\"milliseconds\"}");
		assertThat(columns(document).path("c").toString()).isEqualTo("{\"label\":\"Size\",\"format\":\"bytes\"}");
		assertThat(document.path("schema_version").asInt()).isEqualTo(6);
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
	void documentsWithoutColumnsOnlyGetTheNewVersion() {
		ObjectNode document = (ObjectNode) mapper.readTree(
			"{\"schema_version\":1,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p1\"}]}");

		migrator.migrate(document, 1);

		assertThat(document.toString()).isEqualTo(
			"{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p1\"}]}");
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
		assertThat(document.path("panels").get(6).has("display")).isFalse();
		assertThat(document.path("schema_version").asInt()).isEqualTo(6);
	}

	@Test
	void versionThreeDocumentsOnlyGetTheNewVersion() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":3,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"stat\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 3);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"stat\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");
	}

	@Test
	void versionFourDocumentsOnlyGetTheNewVersion() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":4,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"line\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\",\"interval\":\"1m\"}}]}");

		migrator.migrate(document, 4);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"line\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\",\"interval\":\"1m\"}}]}");
	}

	@Test
	void versionFiveDocumentsOnlyGetTheNewVersion() {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":5,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"table\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");

		migrator.migrate(document, 5);

		assertThat(document.toString()).isEqualTo("{\"schema_version\":6,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},"
			+ "\"panels\":[{\"id\":\"p1\",\"type\":\"table\",\"query\":{\"event_name\":\"x\",\"aggregation\":\"count\"}}]}");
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
		assertThatThrownBy(() -> migrator.migrate(versionOne("{}"), 7)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aMissingStepFailsConstruction() {
		assertThatThrownBy(() -> new DashboardMigrator(List.of())).isInstanceOf(IllegalStateException.class);
	}
}
