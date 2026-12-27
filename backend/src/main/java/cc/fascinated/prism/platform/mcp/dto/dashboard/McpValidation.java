package cc.fascinated.prism.platform.mcp.dto.dashboard;

import java.util.List;

import cc.fascinated.prism.platform.mcp.dto.McpProblem;

public record McpValidation(boolean valid, List<McpProblem> problems) {
}
