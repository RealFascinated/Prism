package cc.fascinated.prism.platform.mcp.dto.dashboard;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record McpDashboardOutline(UUID id, String name, int version, int schemaVersion, JsonNode time, String refresh,
	List<McpVariable> variables, List<McpPanelOutline> panels, Instant updatedAt, JsonNode definition) {
}
