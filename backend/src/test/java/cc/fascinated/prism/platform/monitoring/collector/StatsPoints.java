package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Runs a collector for one window and reads the points it produced.
 */
final class StatsPoints {

	static List<ValidatedMetric> collect(PointCollector collector, Instant end) {
		MetricPoints points = new MetricPoints(end.minus(Duration.ofSeconds(30)), end);
		collector.collect(points);
		return points.points();
	}

	static double value(List<ValidatedMetric> points, String name) {
		return points.stream().filter((point) -> point.name().equals(name)).findFirst().orElseThrow().value();
	}

	static List<String> names(List<ValidatedMetric> points) {
		return points.stream().map(ValidatedMetric::name).toList();
	}
}
