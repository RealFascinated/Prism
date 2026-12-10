package cc.fascinated.prism.analytics.metrics.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record MetricResponse(String name,
	@Schema(description = "counter, gauge or histogram") String kind,
	@Schema(description = "Series of the metric, not counting the overflow series") long seriesCount,
	@Schema(description = "Whether new series were folded into the overflow series because the series limit was reached") boolean overflowing,
	Instant firstSeen, Instant lastSeen) {
}
