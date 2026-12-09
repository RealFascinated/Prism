package cc.fascinated.prism.analytics.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record DashboardResponse(UUID id, String name,
	@Schema(implementation = Object.class) JsonNode definition,
	@Schema(description = "Send this back when updating") int version, boolean starred, Instant createdAt,
	Instant updatedAt) {
}
