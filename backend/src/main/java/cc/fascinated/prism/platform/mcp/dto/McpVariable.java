package cc.fascinated.prism.platform.mcp.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;

public record McpVariable(String name, String label, String property, @JsonProperty("default") JsonNode defaultValue,
	String actorKind) {
}
