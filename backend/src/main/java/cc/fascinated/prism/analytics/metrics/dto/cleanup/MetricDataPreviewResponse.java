package cc.fascinated.prism.analytics.metrics.dto.cleanup;

import io.swagger.v3.oas.annotations.media.Schema;

public record MetricDataPreviewResponse(@Schema(description = "Points that would be deleted") long points) {
}
