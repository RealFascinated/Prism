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
 * Creates a dashboard.
 */
@Component
public class CreateDashboardTool {

	private final McpDashboardWriter writer;

	public CreateDashboardTool(McpDashboardWriter writer) {
		this.writer = writer;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
	@McpTool(name = "create_dashboard", description = """
		Creates a dashboard in a project (needs the EDITOR or ADMIN role in a project that is not archived). \
		Without a definition it starts from the starter dashboard: one time series counting every event. With a \
		definition it must pass validate_dashboard. The name must be unique in the project. Pass dryRun=true to see \
		exactly what would be saved without saving it. Returns the dashboard's version (send it as expectedVersion \
		on edits), the revision number, the outline, warnings (for example a panel that returned no data) and the \
		path of the dashboard in the app. A failure lists every problem with its path and the guide topic to read.""")
	public String createDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard name, 1 to 100 characters, unique in the project") String name,
		@McpToolParam(description = "The full definition (see get_dashboard_schema); leave out for the starter "
			+ "dashboard", required = false) Map<String, Object> definition,
		@McpToolParam(description = "true to only preview the save, default false", required = false) Boolean dryRun) {
		return McpJson.write(writer.create(McpArguments.project(context, project), name, definition,
			Boolean.TRUE.equals(dryRun)));
	}
}
