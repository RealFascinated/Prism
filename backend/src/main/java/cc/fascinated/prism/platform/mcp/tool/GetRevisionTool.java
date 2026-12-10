package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionResponse;
import cc.fascinated.prism.analytics.dashboard.service.DashboardRevisionService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.dto.McpRevision;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Reads one saved revision with its definition.
 */
@Component
public class GetRevisionTool {

	private final DashboardRevisionService revisionService;

	public GetRevisionTool(DashboardRevisionService revisionService) {
		this.revisionService = revisionService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "get_revision", description = """
		Reads one revision of a dashboard with its full definition, as it was saved. Use it to compare with the \
		current dashboard or to recover something removed.""")
	public String getRevision(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "Revision number from list_revisions") int revision) {
		McpCall call = McpArguments.project(context, project);
		DashboardRevisionResponse found = revisionService.get(call.userId(), call.projectId(),
			McpArguments.uuid(dashboard, "dashboard"), revision);
		return McpJson.write(new McpRevision(found.number(), found.name(), found.createdAt(), found.authorName(),
			found.restoredFrom(), found.definition()));
	}
}
