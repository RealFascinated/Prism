package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MetricBucketsTests {

	private static final JsonNode VECTORS = load();

	private static JsonNode load() {
		try {
			return JsonMapper.builder().build().readTree(Files.readString(Path.of("../clients/test-vectors/histogram-v1.json")));
		} catch (java.io.IOException exception) {
			throw new IllegalStateException(exception);
		}
	}

	@Test
	void gammaMatchesTheSharedVectors() {
		assertThat(MetricBuckets.GAMMA).isEqualTo(VECTORS.get("gamma").asDouble());
	}

	@Test
	void indexMatchesTheSharedVectors() {
		for (JsonNode vector : VECTORS.get("index").get("cases")) {
			if (!vector.has("index")) {
				continue;
			}
			assertThat(MetricBuckets.index(vector.get("value").asDouble())).as(vector.get("value").toString())
				.isEqualTo(vector.get("index").asInt());
		}
	}

	@Test
	void collapseMatchesTheSharedVectors() {
		for (JsonNode vector : VECTORS.get("collapse")) {
			TreeMap<Integer, Long> input = counts(vector.get("input"));

			assertThat(MetricBuckets.collapse(input, vector.get("maxBuckets").asInt()))
				.as(vector.get("name").asString()).isEqualTo(counts(vector.get("expected")));
		}
	}

	private static TreeMap<Integer, Long> counts(JsonNode node) {
		TreeMap<Integer, Long> counts = new TreeMap<>();
		node.properties().forEach((entry) -> counts.put(Integer.parseInt(entry.getKey()), entry.getValue().asLong()));
		return counts;
	}
}
