package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.dto.McpProject;
import cc.fascinated.prism.platform.mcp.support.McpAuth;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import cc.fascinated.prism.tenancy.project.service.ProjectService;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;

/**
 * Lists the projects the calling token may use: the user's projects, narrowed to the token's project restriction.
 */
@Component
public class ListProjectsTool {

	private final ProjectService projectService;

	public ListProjectsTool(ProjectService projectService) {
		this.projectService = projectService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_projects", description = """
		Lists the projects this token can use, sorted by org name then project name. Start here: id is the project \
		id every other tool takes. Each project has name, slug, orgId, orgName, role (ADMIN, EDITOR or VIEWER: your \
		role in it; writes need EDITOR or ADMIN), internal (true for Prism's own read-only metrics project, which \
		cannot be changed) and archived (true means read-only). Takes no arguments. A token limited to some \
		projects only lists those.""")
	public String listProjects(McpTransportContext context) {
		AccessTokenPrincipal principal = McpAuth.require(context);
		return McpJson.write(projectService.listAccessibleProjects(principal.userId()).stream()
			.filter((accessible) -> principal.projectIds() == null
				|| principal.projectIds().contains(accessible.listing().project().getId()))
			.map((accessible) -> new McpProject(accessible.listing().project().getId(),
				accessible.listing().project().getName(), accessible.listing().project().getSlug(),
				accessible.listing().project().getOrgId(), accessible.listing().orgName(), accessible.role(),
				accessible.listing().systemOrg(), accessible.listing().project().isArchived()))
			.toList());
	}
}
