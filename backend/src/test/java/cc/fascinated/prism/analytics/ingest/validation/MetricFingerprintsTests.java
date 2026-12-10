package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class MetricFingerprintsTests {

	@Test
	void labelOrderDoesNotChangeTheFingerprint() {
		TreeMap<String, String> first = new TreeMap<>();
		first.put("region", "eu");
		first.put("host", "a");
		TreeMap<String, String> second = new TreeMap<>();
		second.put("host", "a");
		second.put("region", "eu");

		assertThat(MetricFingerprints.of("requests", first)).isEqualTo(MetricFingerprints.of("requests", second));
	}

	@Test
	void fingerprintIsStableAcrossVersions() {
		TreeMap<String, String> labels = new TreeMap<>();
		labels.put("host", "a");

		assertThat(Long.toUnsignedString(MetricFingerprints.of("requests", labels))).isEqualTo("9700479344163877472");
	}

	@Test
	void differentNamesOrLabelsGiveDifferentFingerprints() {
		TreeMap<String, String> hostA = new TreeMap<>();
		hostA.put("host", "a");
		TreeMap<String, String> hostB = new TreeMap<>();
		hostB.put("host", "b");
		TreeMap<String, String> mergedLooking = new TreeMap<>();
		mergedLooking.put("host", "a=1:b");

		assertThat(MetricFingerprints.of("requests", hostA)).isNotEqualTo(MetricFingerprints.of("requests", hostB));
		assertThat(MetricFingerprints.of("requests", hostA)).isNotEqualTo(MetricFingerprints.of("errors", hostA));
		assertThat(MetricFingerprints.of("requests", hostA)).isNotEqualTo(MetricFingerprints.of("requests", mergedLooking));
	}
}
