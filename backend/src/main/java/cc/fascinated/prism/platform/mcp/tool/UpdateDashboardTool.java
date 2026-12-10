package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import cc.fascinated.prism.platform.mcp.write.McpDashboardWriter;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Replaces a dashboard's whole definition.
 */
@Component
public class UpdateDashboardTool {

	private final McpDashboardWriter writer;

	public UpdateDashboardTool(McpDashboardWriter writer) {
		this.writer = writer;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
	@McpTool(name = "update_dashboard", description = """
		Replaces the whole definition of a dashboard. Use it for big rewrites; for a few changes edit_dashboard is \
		safer and shorter. The name is kept. expectedVersion is required: the version from get_dashboard, a stale one \
		fails with version_conflict and the current version. Pass dryRun=true to see exactly what would be saved \
		without saving it. Returns the new version, revision number, outline, warnings and the path in the app. A \
		failure lists every problem with its path and the guide topic to read.""")
	public String updateDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "The new full definition (see get_dashboard_schema)") Map<String, Object> definition,
		@McpToolParam(description = "The version you read from get_dashboard") Integer expectedVersion,
		@McpToolParam(description = "true to only preview the save, default false", required = false) Boolean dryRun) {
		return McpJson.write(writer.update(McpArguments.project(context, project), dashboard, definition,
			expectedVersion, Boolean.TRUE.equals(dryRun)));
	}
}
