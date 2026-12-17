package cc.fascinated.prism.analytics.metrics.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record MetricCardinalityEntry(String name, String kind,
	@Schema(description = "Series of the metric, not counting the overflow series") long seriesCount,
	@OptionalProperty @Schema(description = "When the overflow series was first written; absent when the metric has not overflowed") Instant overflowSince) {
}
