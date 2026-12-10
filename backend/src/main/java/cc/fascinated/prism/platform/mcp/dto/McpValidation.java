package cc.fascinated.prism.platform.mcp.dto;

import java.util.List;

public record McpValidation(boolean valid, List<McpProblem> problems) {
}
