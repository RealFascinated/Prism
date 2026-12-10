package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import cc.fascinated.prism.platform.mcp.write.McpDashboardWriter;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Copies a dashboard under a new name.
 */
@Component
public class DuplicateDashboardTool {

	private final McpDashboardWriter writer;

	public DuplicateDashboardTool(McpDashboardWriter writer) {
		this.writer = writer;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
	@McpTool(name = "duplicate_dashboard", description = """
		Creates a new dashboard with the definition of an existing one, under a new name that is unique in the \
		project. Handy for trying a bigger change without touching the original. Pass dryRun=true to see exactly \
		what would be saved without saving it. Returns the new dashboard's version, revision number, outline, \
		warnings and path in the app.""")
	public String duplicateDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id to copy, from list_dashboards") String dashboard,
		@McpToolParam(description = "Name of the copy, 1 to 100 characters, unique in the project") String name,
		@McpToolParam(description = "true to only preview the save, default false", required = false) Boolean dryRun) {
		return McpJson.write(writer.duplicate(McpArguments.project(context, project), dashboard, name,
			Boolean.TRUE.equals(dryRun)));
	}
}
