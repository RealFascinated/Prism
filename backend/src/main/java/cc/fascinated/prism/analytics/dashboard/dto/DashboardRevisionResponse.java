package cc.fascinated.prism.analytics.dashboard.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record DashboardRevisionResponse(int number, String name,
	@Schema(implementation = Object.class) JsonNode definition, Instant createdAt,
	@Schema(description = "Null when the account is gone") UUID authorId,
	@Schema(description = "The author's current display name; null when the account is gone") String authorName,
	@Schema(description = "The author's current address; null when the account is gone") String authorEmail,
	@Schema(description = "The revision this one was restored from; null for an ordinary save") Integer restoredFrom,
	@Schema(description = "The access token name when the revision was saved through MCP; null for a save from the app") String source) {
}
