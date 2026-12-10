package cc.fascinated.prism.platform.mcp.dto;

import java.util.Map;

public record McpSeriesSummary(Map<String, String> group, int points, Double min, Double max, Double avg, Double last) {
}
