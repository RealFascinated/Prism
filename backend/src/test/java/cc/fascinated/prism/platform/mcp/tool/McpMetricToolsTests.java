package cc.fascinated.prism.platform.mcp.tool;

import static cc.fascinated.prism.support.McpTestClient.ok;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The metric discovery tools and metric panels in the dashboard tools, through the real {@code /api/mcp} endpoint over
 * metrics that went in through the real ingest endpoint.
 */
@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=2", "prism.ingest.max-series-per-project=200"})
class McpMetricToolsTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private McpTestClient mcp;
	private Account owner;
	private UUID projectId;
	private UUID foreignProjectId;
	private String token;
	private String ingestKey;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		mcp = new McpTestClient(port);
		owner = accounts().signUp();
		Account outsider = accounts().signUp();
		projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "web");
		foreignProjectId = ProjectFixtures.createProject(outsider, accounts().createOrg(outsider), "other");
		ingestKey = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		Instant end = Instant.now().minusSeconds(60);
		ingest(MetricFixtures.counter("http_requests", Map.of("route", "/a"), end, 4),
			MetricFixtures.counter("http_requests", Map.of("route", "/b"), end, 6),
			MetricFixtures.counter("http_requests", Map.of("route", "/c"), end, 1),
			MetricFixtures.gauge("memory_bytes", Map.of(), end, 512));
		token = accounts().createAccessToken(owner, "t-" + UUID.randomUUID(), "[\"dashboards:read\"]", null);
	}

	private void ingest(Object... points) throws Exception {
		IngestClient.Response response = new IngestClient(port)
			.post(ingestKey, MetricFixtures.batch(Arrays.asList(points)));
		assertThat(response.status()).isEqualTo(200);
	}

	private static List<String> texts(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach((element) -> values.add(element.get(field).asString()));
		return values;
	}

	private static Object panel(String query) {
		return MAPPER.readValue("{\"id\":\"p\",\"title\":\"P\",\"type\":\"timeseries\",\"query\":" + query + "}",
			Map.class);
	}

	@Test
	void listMetricsReturnsKindsAndSeriesCounts() throws Exception {
		JsonNode metrics = ok(mcp.call(token, "list_metrics", projectId)).get("items");

		assertThat(texts(metrics, "name")).containsExactly("http_requests", "memory_bytes");
		assertThat(metrics.get(0).get("kind").asString()).isEqualTo("counter");
		assertThat(metrics.get(0).get("overflowing").asBoolean()).isTrue();
		assertThat(metrics.get(1).get("kind").asString()).isEqualTo("gauge");
		assertThat(texts(ok(mcp.call(token, "list_metrics", projectId, "prefix", "MEM")).get("items"), "name")).containsExactly("memory_bytes");
	}

	@Test
	void listMetricsPagesEveryMetricItHolds() throws Exception {
		Instant end = Instant.now().minusSeconds(30);
		List<Object> points = new ArrayList<>();
		for (int index = 0; index < 120; index++) {
			points.add(MetricFixtures.counter("metric_" + index, Map.of(), end, index));
		}
		ingest(points.toArray());

		List<String> names = new ArrayList<>();
		String cursor = null;
		int pages = 0;
		do {
			JsonNode page = cursor == null ? ok(mcp.call(token, "list_metrics", projectId, "limit", 20))
				: ok(mcp.call(token, "list_metrics", projectId, "limit", 20, "cursor", cursor));
			page.get("items").forEach((item) -> names.add(item.get("name").asString()));
			cursor = page.has("nextCursor") ? page.get("nextCursor").asString() : null;
			pages++;
		} while (cursor != null);

		assertThat(pages).isEqualTo(7);
		assertThat(names).hasSize(122).doesNotHaveDuplicates().contains("metric_0", "metric_119", "http_requests",
			"memory_bytes");
	}

	@Test
	void labelsValuesAndSeriesAreListed() throws Exception {
		assertThat(texts(ok(mcp.call(token, "list_metric_labels", projectId, "metric", "http_requests")).get("keys"), "key"))
			.contains("route");
		assertThat(texts(ok(mcp.call(token, "list_label_values", projectId, "metric", "http_requests", "key", "route")).get("items"),
			"value")).contains("/a", "/b");
		JsonNode series = ok(mcp.call(token, "list_metric_series", projectId, "metric", "http_requests", "labels", Map.of("route", "/a")))
			.get("items");
		assertThat(series.size()).isEqualTo(1);
		assertThat(series.get(0).get("labels").get("route").asString()).isEqualTo("/a");
		assertThat(mcp.call(token, "list_metric_labels", projectId, "metric", "nothing").isError()).isTrue();
	}

	@Test
	void cardinalityShowsLimitsAndOverflowingMetrics() throws Exception {
		JsonNode cardinality = ok(mcp.call(token, "get_metric_cardinality", projectId));

		assertThat(cardinality.get("maxSeriesPerMetric").asInt()).isEqualTo(2);
		assertThat(cardinality.get("metricCount").asInt()).isEqualTo(2);
		assertThat(cardinality.get("overflowingMetrics").asInt()).isEqualTo(1);
		assertThat(cardinality.get("top").get(0).get("name").asString()).isEqualTo("http_requests");
		assertThat(cardinality.get("top").get(0).hasNonNull("overflowSince")).isTrue();
	}

	@Test
	void metricToolsStayInsideTheProject() throws Exception {
		ToolResult foreign = mcp.call(token, "list_metrics", Map.of("project", foreignProjectId.toString()));

		assertThat(foreign.isError()).isTrue();
	}

	@Test
	void previewPanelRunsAMetricPanel() throws Exception {
		JsonNode preview = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"aggregation\":\"latest\",\"interval\":\"auto\"}")));

		assertThat(preview.has("problems") && !preview.get("problems").isNull()).isFalse();
		assertThat(preview.get("max").asDouble()).isEqualTo(512.0);
	}

	@Test
	void previewHintsNameTheClosestMetricAndMissingLabels() throws Exception {
		JsonNode unknown = ok(mcp.call(token, "preview_panel", projectId, "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"http_request\",\"aggregation\":\"sum\",\"interval\":\"auto\"}")));
		assertThat(unknown.get("hints").toString()).contains("http_requests");

		JsonNode label = ok(mcp.call(token, "preview_panel", projectId, "panel", panel("{\"source\":\"metrics\",\"metric\":\"http_requests\","
			+ "\"aggregation\":\"sum\",\"group_by\":[\"nope\"],\"interval\":\"auto\","
			+ "\"filters\":[{\"property\":\"nope\",\"op\":\"eq\",\"value\":\"x\"}]}")));
		assertThat(label.get("hints").toString()).contains("label nope", "route");
	}

	@Test
	void aKindMismatchNamesTheValidAggregations() throws Exception {
		ToolResult mismatch = mcp.call(token, "preview_panel", projectId, "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"aggregation\":\"p95\",\"interval\":\"auto\"}"));

		assertThat(mismatch.isError()).isTrue();
		assertThat(mismatch.text()).contains("aggregation_not_supported_for_kind", "latest");
	}

	@Test
	void validateDashboardAcceptsMetricPanelsAndRejectsMixedOnes() throws Exception {
		String valid = "{\"schema_version\":" + DashboardMigrator.CURRENT_VERSION + ",\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p\","
			+ "\"title\":\"P\",\"type\":\"timeseries\",\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":"
			+ "{\"source\":\"metrics\",\"metric\":\"http_requests\",\"aggregation\":\"rate\",\"per\":\"1s\"}}]}";
		assertThat(ok(mcp.call(token, "validate_dashboard", projectId, "definition", MAPPER.readValue(valid, Map.class))).get("valid")
			.asBoolean()).isTrue();

		String mixed = valid.replace("\"metric\":\"http_requests\"", "\"metric\":\"http_requests\",\"event_name\":\"x\"");
		assertThat(ok(mcp.call(token, "validate_dashboard", projectId, "definition", MAPPER.readValue(mixed, Map.class))).get("valid")
			.asBoolean()).isFalse();
	}
}
