package cc.fascinated.prism.platform.mcp.tool;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.McpTestClient;
import cc.fascinated.prism.support.McpTestClient.ToolResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The metric discovery tools and metric panels in the dashboard tools, through the real {@code /api/mcp} endpoint over
 * metrics that went in through the real ingest endpoint.
 */
@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=2", "prism.ingest.max-series-per-project=50"})
class McpMetricToolsTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private McpTestClient mcp;
	private Account owner;
	private UUID projectId;
	private UUID foreignProjectId;
	private String token;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		mcp = new McpTestClient(port);
		owner = accounts.signUp();
		Account outsider = accounts.signUp();
		projectId = createProject(owner, accounts.createOrg(owner), "web");
		foreignProjectId = createProject(outsider, accounts.createOrg(outsider), "other");
		ingest(counter("http_requests", Map.of("route", "/a"), 4), counter("http_requests", Map.of("route", "/b"), 6),
			counter("http_requests", Map.of("route", "/c"), 1), gauge("memory_bytes", 512));
		token = createToken("[\"dashboards:read\"]");
	}

	private UUID createProject(Account account, UUID orgId, String slug) throws Exception {
		Reply project = account.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\"}");
		assertThat(project.status()).isEqualTo(201);
		return UUID.fromString(project.body().get("id").asString());
	}

	private String createToken(String scopesJson) throws Exception {
		Reply created = owner.client().post("/api/v1/user/access-tokens",
			"{\"name\":\"t-" + UUID.randomUUID() + "\",\"scopes\":" + scopesJson + "}");
		assertThat(created.status()).isEqualTo(201);
		return created.body().get("token").asString();
	}

	private static Map<String, Object> point(String name, String kind, Map<String, String> labels, double value) {
		long end = Instant.now().minusSeconds(60).toEpochMilli();
		Map<String, Object> point = new LinkedHashMap<>();
		point.put("name", name);
		point.put("kind", kind);
		point.put("labels", labels);
		point.put("start", end - 10_000);
		point.put("end", end);
		point.put("value", value);
		return point;
	}

	private static Map<String, Object> counter(String name, Map<String, String> labels, double value) {
		return point(name, "counter", labels, value);
	}

	private static Map<String, Object> gauge(String name, double value) {
		return point(name, "gauge", Map.of(), value);
	}

	private void ingest(Object... points) throws Exception {
		String key = "prism_" + UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins) "
			+ "VALUES (?, 'k', 'SECRET', 'prism_', ?, '{}')", projectId, HashUtils.sha256(key));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("batch_id", UUID.randomUUID().toString());
		body.put("sent_at", Instant.now().toString());
		body.put("metrics", List.of(points));
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
				.header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body))).build(),
			HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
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

	private static Object panel(String query) {
		return MAPPER.readValue("{\"id\":\"p\",\"title\":\"P\",\"type\":\"timeseries\",\"query\":" + query + "}",
			Map.class);
	}

	@Test
	void listMetricsReturnsKindsAndSeriesCounts() throws Exception {
		JsonNode metrics = ok(call("list_metrics")).get("items");

		assertThat(texts(metrics, "name")).containsExactly("http_requests", "memory_bytes");
		assertThat(metrics.get(0).get("kind").asString()).isEqualTo("counter");
		assertThat(metrics.get(0).get("overflowing").asBoolean()).isTrue();
		assertThat(metrics.get(1).get("kind").asString()).isEqualTo("gauge");
		assertThat(texts(ok(call("list_metrics", "prefix", "MEM")).get("items"), "name")).containsExactly("memory_bytes");
	}

	@Test
	void labelsValuesAndSeriesAreListed() throws Exception {
		assertThat(texts(ok(call("list_metric_labels", "metric", "http_requests")).get("keys"), "key"))
			.contains("route");
		assertThat(texts(ok(call("list_label_values", "metric", "http_requests", "key", "route")).get("items"),
			"value")).contains("/a", "/b");
		JsonNode series = ok(call("list_metric_series", "metric", "http_requests", "labels", Map.of("route", "/a")))
			.get("items");
		assertThat(series.size()).isEqualTo(1);
		assertThat(series.get(0).get("labels").get("route").asString()).isEqualTo("/a");
		assertThat(call("list_metric_labels", "metric", "nothing").isError()).isTrue();
	}

	@Test
	void cardinalityShowsLimitsAndOverflowingMetrics() throws Exception {
		JsonNode cardinality = ok(call("get_metric_cardinality"));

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
		JsonNode preview = ok(call("preview_panel", "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"aggregation\":\"latest\",\"interval\":\"auto\"}")));

		assertThat(preview.has("problems") && !preview.get("problems").isNull()).isFalse();
		assertThat(preview.get("max").asDouble()).isEqualTo(512.0);
	}

	@Test
	void previewHintsNameTheClosestMetricAndMissingLabels() throws Exception {
		JsonNode unknown = ok(call("preview_panel", "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"http_request\",\"aggregation\":\"sum\",\"interval\":\"auto\"}")));
		assertThat(unknown.get("hints").toString()).contains("http_requests");

		JsonNode label = ok(call("preview_panel", "panel", panel("{\"source\":\"metrics\",\"metric\":\"http_requests\","
			+ "\"aggregation\":\"sum\",\"group_by\":[\"nope\"],\"interval\":\"auto\","
			+ "\"filters\":[{\"property\":\"nope\",\"op\":\"eq\",\"value\":\"x\"}]}")));
		assertThat(label.get("hints").toString()).contains("label nope", "route");
	}

	@Test
	void aKindMismatchNamesTheValidAggregations() throws Exception {
		ToolResult mismatch = call("preview_panel", "panel", panel(
			"{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"aggregation\":\"p95\",\"interval\":\"auto\"}"));

		assertThat(mismatch.isError()).isTrue();
		assertThat(mismatch.text()).contains("aggregation_not_supported_for_kind", "latest");
	}

	@Test
	void validateDashboardAcceptsMetricPanelsAndRejectsMixedOnes() throws Exception {
		String valid = "{\"schema_version\":14,\"time\":{\"from\":\"now-1h\",\"to\":\"now\"},\"panels\":[{\"id\":\"p\","
			+ "\"title\":\"P\",\"type\":\"timeseries\",\"grid\":{\"x\":0,\"y\":0,\"w\":12,\"h\":8},\"query\":"
			+ "{\"source\":\"metrics\",\"metric\":\"http_requests\",\"aggregation\":\"rate\",\"per\":\"1s\"}}]}";
		assertThat(ok(call("validate_dashboard", "definition", MAPPER.readValue(valid, Map.class))).get("valid")
			.asBoolean()).isTrue();

		String mixed = valid.replace("\"metric\":\"http_requests\"", "\"metric\":\"http_requests\",\"event_name\":\"x\"");
		assertThat(ok(call("validate_dashboard", "definition", MAPPER.readValue(mixed, Map.class))).get("valid")
			.asBoolean()).isFalse();
	}
}
