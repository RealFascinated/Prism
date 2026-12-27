package cc.fascinated.prism.analytics.ingest.validation.metric;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class MetricFingerprintsTests {

	@Test
	void fingerprintIsStableAcrossVersions() {
		TreeMap<String, String> labels = new TreeMap<>();
		labels.put("host", "a");

		assertThat(Long.toUnsignedString(MetricFingerprints.of("requests", labels))).isEqualTo("9700479344163877472");
	}
}
