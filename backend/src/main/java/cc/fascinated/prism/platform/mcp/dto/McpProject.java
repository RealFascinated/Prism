package cc.fascinated.prism.platform.mcp.dto;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.util.UUID;

public record McpProject(UUID id, String name, String slug, String type, UUID orgId, String orgName,
	ProjectRole role, boolean internal, boolean archived) {
}
