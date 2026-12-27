package cc.fascinated.prism.platform.mcp.dto.dashboard;

import tools.jackson.databind.JsonNode;

public record McpPanelOutline(String id, String type, String title, JsonNode grid, String event, String query,
	Boolean collapsed) {
}
