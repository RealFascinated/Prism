package cc.fascinated.prism.analytics.metrics.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

public record MetricCardinalityResponse(
	@Schema(description = "Series in the project, not counting overflow series") long projectSeries,
	long maxSeriesPerProject, long maxSeriesPerMetric, long metricCount,
	@Schema(description = "Metrics that have an overflow series") long overflowingMetrics,
	@Schema(description = "The metrics with the most series, most first") List<MetricCardinalityEntry> top) {
}
