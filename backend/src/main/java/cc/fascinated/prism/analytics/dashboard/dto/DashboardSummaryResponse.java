package cc.fascinated.prism.analytics.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record DashboardSummaryResponse(UUID id, String name,
	@Schema(description = "Whether you starred it") boolean starred, int version, Instant updatedAt) {
}
