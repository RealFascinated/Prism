package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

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

	@Test
	void bucketIndexMatchesTheSharedVectors() {
		int checked = 0;
		for (JsonNode vector : VECTORS.path("index").path("cases")) {
			if (vector.path("zero").asBoolean(false)) {
				assertThat(vector.get("value").asDouble()).isLessThanOrEqualTo(0);
				continue;
			}
			double value = vector.get("value").asDouble();
			int index = (int) Math.ceil(Math.log(value) / Math.log(MetricBuckets.GAMMA));
			assertThat(index).as("value %s", value).isEqualTo(vector.get("index").asInt());
			checked++;
		}
		assertThat(checked).isGreaterThan(5);
	}

	@Test
	void representativeValueMatchesTheSharedVectors() {
		double tolerance = VECTORS.path("representative").get("relativeTolerance").asDouble();
		for (JsonNode vector : VECTORS.path("representative").path("cases")) {
			double expected = vector.get("value").asDouble();
			assertThat(MetricBuckets.representativeValue(vector.get("index").asInt())).isCloseTo(expected,
				within(expected * tolerance));
		}
	}
}
