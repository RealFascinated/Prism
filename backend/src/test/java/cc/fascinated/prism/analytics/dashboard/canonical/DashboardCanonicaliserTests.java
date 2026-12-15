package cc.fascinated.prism.analytics.dashboard.canonical;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class DashboardCanonicaliserTests {

	private final JsonMapper mapper = JsonMapper.builder().build();

	private ObjectNode filled(String panels) {
		ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\","
			+ "\"to\":\"now\"},\"panels\":[" + panels + "]}");
		DashboardCanonicaliser.fill(document);
		return document;
	}

	private JsonNode schemaDefault(String... pointer) throws Exception {
		try (InputStream stream = new ClassPathResource("dashboard/definition.schema.json").getInputStream()) {
			JsonNode node = mapper.readTree(stream);
			for (String segment : pointer) {
				node = node.path(segment);
			}
			return node.path("default");
		}
	}

	@Test
	void valuesAlreadyPresentAreNeverChanged() {
		ObjectNode document = filled("{\"id\":\"r\",\"type\":\"row\",\"collapsed\":true},"
			+ "{\"id\":\"s\",\"type\":\"stat\",\"query\":{\"source\":\"usage\"},\"display\":{\"format\":\"bytes\",\"reduce\":\"sum\"}}");

		assertThat(document.path("panels").get(0).path("collapsed").asBoolean()).isTrue();
		assertThat(document.path("panels").get(1).path("display").toString())
			.isEqualTo("{\"format\":\"bytes\",\"reduce\":\"sum\"}");
		assertThat(document.path("panels").get(1).path("query").path("source").asString()).isEqualTo("usage");
	}

	@Test
	void aUsageTableGetsNoOrderBy() {
		ObjectNode document = filled("{\"id\":\"t\",\"type\":\"table\",\"query\":{\"source\":\"usage\","
			+ "\"metrics\":[{\"key\":\"n\",\"aggregation\":\"sum\",\"property\":\"events\"}]}}");

		assertThat(document.path("panels").get(0).path("query").has("order_by")).isFalse();
	}

	@Test
	void anOrderByWithoutADirectionIsDescending() {
		ObjectNode document = filled("{\"id\":\"t\",\"type\":\"table\",\"query\":{\"order_by\":{\"by\":\"n\"},"
			+ "\"metrics\":[{\"key\":\"n\",\"aggregation\":\"count\"}]}}");

		assertThat(document.path("panels").get(0).path("query").path("order_by").toString())
			.isEqualTo("{\"by\":\"n\",\"direction\":\"desc\"}");
	}

	@Test
	void everyFilledValueIsTheDefaultTheSchemaDeclares() throws Exception {
		ObjectNode document = filled("{\"id\":\"s\",\"type\":\"stat\",\"query\":{}},{\"id\":\"p\",\"type\":\"pie\",\"query\":{}},"
			+ "{\"id\":\"t\",\"type\":\"table\",\"query\":{\"metrics\":[{\"key\":\"n\",\"aggregation\":\"count\"}]}},"
			+ "{\"id\":\"r\",\"type\":\"row\"}");
		JsonNode stat = document.path("panels").get(0);
		JsonNode pie = document.path("panels").get(1);
		JsonNode table = document.path("panels").get(2);

		assertThat(document.path("refresh")).isEqualTo(schemaDefault("properties", "refresh"));
		assertThat(document.path("shared_crosshair")).isEqualTo(schemaDefault("properties", "shared_crosshair"));
		assertThat(document.path("panels").get(3).path("collapsed"))
			.isEqualTo(schemaDefault("properties", "panels", "items", "properties", "collapsed"));
		assertThat(stat.path("query").path("source")).isEqualTo(schemaDefault("$defs", "query", "properties", "source"));
		assertThat(table.path("query").path("order_by").path("direction"))
			.isEqualTo(schemaDefault("$defs", "query", "properties", "order_by", "properties", "direction"));
		assertThat(stat.path("display").path("format")).isEqualTo(schemaDefault("$defs", "display", "properties", "format"));
		assertThat(stat.path("display").path("reduce")).isEqualTo(schemaDefault("$defs", "display", "properties", "reduce"));
		assertThat(pie.path("display").path("donut")).isEqualTo(schemaDefault("$defs", "display", "properties", "donut"));
		assertThat(pie.path("display").path("legend").asString()).isEqualTo("bottom");
		assertThat(pie.path("display").path("max_slices"))
			.isEqualTo(schemaDefault("$defs", "display", "properties", "max_slices"));
	}

	@Test
	void aHeatmapGetsTheDefaultColorScale() throws Exception {
		ObjectNode document = filled("{\"id\":\"h\",\"type\":\"heatmap\",\"query\":{}}");

		assertThat(document.path("panels").get(0).path("display").path("color_scale"))
			.isEqualTo(schemaDefault("$defs", "display", "properties", "color_scale"));
	}

	@Test
	void timeSeriesAndBarPanelsGetATopLegendWhileStatsAndTablesGetNone() {
		ObjectNode document = filled("{\"id\":\"t\",\"type\":\"timeseries\",\"query\":{}},{\"id\":\"b\",\"type\":\"bar\",\"query\":{}},"
			+ "{\"id\":\"s\",\"type\":\"stat\",\"query\":{}},{\"id\":\"h\",\"type\":\"timeseries\",\"query\":{},"
			+ "\"display\":{\"legend\":\"hidden\"}}");

		assertThat(document.path("panels").get(0).path("display").path("legend").asString()).isEqualTo("top");
		assertThat(document.path("panels").get(1).path("display").path("legend").asString()).isEqualTo("top");
		assertThat(document.path("panels").get(2).path("display").has("legend")).isFalse();
		assertThat(document.path("panels").get(3).path("display").path("legend").asString()).isEqualTo("hidden");
	}
}
