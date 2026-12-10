package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.service.DashboardService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.DashboardOutlines;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Reads one dashboard as an outline.
 */
@Component
public class GetDashboardTool {

	private final DashboardService dashboardService;

	public GetDashboardTool(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "get_dashboard", description = """
		Reads a dashboard. By default it returns an outline: id, name, version, time range, refresh, variables and \
		one entry per panel (id, type, title, grid, event and a one-line query summary such as `avg(tps) by server, \
		auto`). Set include_definition=true for the full definition, which is long; ask for it only when you need \
		exact queries or display settings. version is what edits must send back.""")
	public String getDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "Also return the full definition, default false", required = false) Boolean includeDefinition) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(DashboardOutlines.outline(dashboardService.get(call.userId(), call.projectId(),
			McpArguments.uuid(dashboard, "dashboard")), Boolean.TRUE.equals(includeDefinition)));
	}
}
