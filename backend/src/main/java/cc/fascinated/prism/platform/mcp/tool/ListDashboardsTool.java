package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.service.DashboardService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.McpPaging;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Lists a project's dashboards.
 */
@Component
public class ListDashboardsTool {

	private final DashboardService dashboardService;

	public ListDashboardsTool(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_dashboards", description = """
		Lists a project's dashboards by name without their contents. id is what get_dashboard and list_revisions \
		take; version is what edits must send back. Returns items and nextCursor (pass it as cursor for the next \
		page).""")
	public String listDashboards(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboards per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(dashboardService.list(call.userId(), call.projectId()), limit, cursor));
	}
}
