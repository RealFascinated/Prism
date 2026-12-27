package cc.fascinated.prism.platform.mcp.dto.dashboard;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

public record McpRevision(int number, String name, Instant createdAt, String authorName, Integer restoredFrom,
	JsonNode definition) {
}
