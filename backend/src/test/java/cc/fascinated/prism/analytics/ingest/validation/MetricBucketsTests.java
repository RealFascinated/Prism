package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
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
}
