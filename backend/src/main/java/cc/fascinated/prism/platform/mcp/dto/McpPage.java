package cc.fascinated.prism.platform.mcp.dto;

import java.util.List;

public record McpPage<T>(List<T> items, String nextCursor) {
}
