package cc.fascinated.prism.platform.mcp.dto;

import java.time.Instant;

public record McpRevisionSummary(int number, String name, Instant createdAt, String authorName, Integer restoredFrom) {
}
