package cc.fascinated.prism.analytics.metrics.dto.cleanup;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record UnusedMetricResponse(String name,
	@Schema(description = "counter, gauge or histogram") String kind,
	Instant lastSeen,
	@Schema(description = "Points still stored for the metric") long points) {
}
