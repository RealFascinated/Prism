package cc.fascinated.prism.analytics.dashboard.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record DashboardRevisionSummaryResponse(int number, String name, Instant createdAt,
	@OptionalProperty @Schema(description = "Null when the account is gone") UUID authorId,
	@OptionalProperty @Schema(description = "The author's current display name; null when the account is gone") String authorName,
	@OptionalProperty @Schema(description = "The author's current address; null when the account is gone") String authorEmail,
	@OptionalProperty @Schema(description = "The revision this one was restored from; null for an ordinary save") Integer restoredFrom,
	@OptionalProperty @Schema(description = "The access token name when the revision was saved through MCP; null for a save from the app") String source) {
}
