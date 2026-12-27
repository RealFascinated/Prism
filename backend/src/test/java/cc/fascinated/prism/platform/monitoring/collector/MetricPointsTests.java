package cc.fascinated.prism.platform.monitoring.collector;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MetricPointsTests {

	private static final Instant END = Instant.parse("2026-03-04T10:00:00Z");

	private final MetricPoints points = new MetricPoints(END.minusSeconds(30), END);

	@Test
	void labelsAreSortedAndLongValuesAreShortened() {
		points.gauge("memory", 1, new LinkedHashMap<>(Map.of("z", "last", "a", "x".repeat(500))));

		ValidatedMetric point = points.points().getFirst();
		assertThat(point.labels().keySet()).containsExactly("a", "z");
		assertThat(point.labels().get("a")).hasSize(MetricPoints.MAX_LABEL_VALUE_LENGTH);
		assertThat(point.start()).isEqualTo(END.minusSeconds(30));
		assertThat(point.end()).isEqualTo(END);
	}

	@Test
	void valuesThatAreNotFiniteAreDropped() {
		points.gauge("a", Double.NaN);
		points.gauge("b", Double.POSITIVE_INFINITY);
		points.counter("c", Double.NaN, Map.of());
		points.counter("d", 0, Map.of());
		points.counter("e", -1, Map.of());

		assertThat(points.points()).isEmpty();
	}

	@Test
	void countersOfOneSeriesAddUpAndGaugesTakeTheLatest() {
		points.counter("requests", 2, Map.of("route", "/a"));
		points.counter("requests", 3, Map.of("route", "/a"));
		points.gauge("queue", 4);
		points.gauge("queue", 9);

		List<ValidatedMetric> stored = points.points();
		assertThat(stored).extracting(ValidatedMetric::kind).containsExactly(MetricKind.COUNTER, MetricKind.GAUGE);
		assertThat(stored).extracting(ValidatedMetric::value).containsExactly(5.0, 9.0);
	}
}
