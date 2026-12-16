package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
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

	@Test
	void moreLabelsThanAMetricMayCarryIsAProgrammingError() {
		Map<String, String> labels = new LinkedHashMap<>();
		for (int index = 0; index <= MetricPoints.MAX_LABELS; index++) {
			labels.put("label_" + index, "value");
		}

		assertThatThrownBy(() -> points.gauge("wide", 1, labels)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void theWindowMustEndAfterItStarts() {
		assertThatThrownBy(() -> new MetricPoints(END, END)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void repeatedPointsTakeTheNewWindow() {
		points.gauge("slow", 7);
		MetricPoints later = new MetricPoints(END, END.plusSeconds(30));

		later.repeat(points.points());

		assertThat(later.points().getFirst().end()).isEqualTo(END.plusSeconds(30));
		assertThat(later.points().getFirst().value()).isEqualTo(7.0);
	}

	@Test
	void readFailuresAreCounterPointsPerFigure() {
		points.readFailed("storage");
		points.readFailed("storage");
		points.readFailed("job queue");

		assertThat(points.points()).extracting(ValidatedMetric::name).containsOnly(MetricPoints.READ_FAILURES);
		assertThat(points.points()).extracting(ValidatedMetric::kind).containsOnly(MetricKind.COUNTER);
		assertThat(points.points()).extracting((point) -> point.labels().get("figure"), ValidatedMetric::value)
			.containsExactly(tuple("storage", 2.0),
				tuple("job queue", 1.0));
	}
}
