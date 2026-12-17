package cc.fascinated.prism;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.dto.IngestRequest;
import cc.fascinated.prism.analytics.ingest.dto.IngestResponse;
import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the committed {@code openapi.json} in sync with the springdoc output. With {@code -Pexport} semantics
 * ({@code prism.openapi.export=true}, see the {@code exportOpenApi} Gradle task) it rewrites the file instead.
 */
class OpenApiSpecTests extends IntegrationTestBase {

	@Test
	void committedSpecMatchesGeneratedSpec() throws Exception {
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v3/api-docs")).build(),
			HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		JsonMapper mapper = JsonMapper.builder().enable(tools.jackson.databind.SerializationFeature.INDENT_OUTPUT)
			.enable(tools.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
		JsonNode generated = mapper.readTree(response.body());
		String pretty = mapper.writeValueAsString(generated) + "\n";
		Path target = Path.of("openapi.json");
		if (Boolean.getBoolean("prism.openapi.export")) {
			Files.writeString(target, pretty);
		} else {
			assertThat(Files.readString(target)).as("openapi.json is stale; run ./gradlew exportOpenApi").isEqualTo(pretty);
		}
	}

	@Test
	void ingestSchemasUseWireNames() throws Exception {
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v3/api-docs")).build(),
			HttpResponse.BodyHandlers.ofString());
		JsonNode schemas = JsonMapper.builder().build().readTree(response.body()).get("components").get("schemas");
		assertThat(propertyNames(schemas.get("IngestRequest")))
			.containsExactlyInAnyOrder("batch_id", "sent_at", "api_key", "events", "metrics");
		assertThat(propertyNames(schemas.get("IngestEvent")))
			.containsExactlyInAnyOrder("event_name", "timestamp", "value", "actor_kind", "actor_id", "properties", "client_ip");
		assertThat(schemas.get("IngestEvent").get("properties").get("client_ip").get("writeOnly").asBoolean())
			.as("client_ip is request-only and must never appear in a response schema").isTrue();
		assertThat(schemas.get("IngestEvent").get("properties").get("actor_kind").get("example").asString())
			.isEqualTo("actor");
		assertThat(propertyNames(schemas.get("IngestMetric")))
			.containsExactlyInAnyOrder("name", "kind", "labels", "start", "end", "value", "histogram");
		assertThat(propertyNames(schemas.get("IngestHistogram")))
			.containsExactlyInAnyOrder("count", "sum", "min", "max", "zero", "buckets");
		assertThat(propertyNames(schemas.get("IngestResponse"))).containsExactlyInAnyOrder("accepted", "rejected",
			"accepted_metrics", "overflowed_metrics", "rejected_metrics");
		assertThat(propertyNames(schemas.get("RejectedEvent"))).containsExactlyInAnyOrder("index", "code", "message");
		assertThat(propertyNames(schemas.get("RejectedMetric"))).containsExactlyInAnyOrder("index", "code", "message");
	}

	private static java.util.List<String> propertyNames(JsonNode schema) {
		return schema.get("properties").propertyNames().stream().toList();
	}
}
