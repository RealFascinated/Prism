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
 * Restores an old revision of a dashboard.
 */
@Component
public class RestoreRevisionTool {

	private final McpDashboardWriter writer;

	public RestoreRevisionTool(McpDashboardWriter writer) {
		this.writer = writer;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
	@McpTool(name = "restore_revision", description = """
		Makes a dashboard equal to one of its earlier revisions (numbers from list_revisions) by saving that content \
		as a new revision; history is kept. The revision is checked again and refused with revision_not_restorable \
		when it no longer passes. Pass dryRun=true to see exactly what would be saved without saving it. Returns the \
		new version, revision number, outline, warnings and the path in the app.""")
	public String restoreRevision(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "Revision number from list_revisions") Integer revision,
		@McpToolParam(description = "true to only preview the save, default false", required = false) Boolean dryRun) {
		return McpJson.write(writer.restore(McpArguments.project(context, project), dashboard, revision,
			Boolean.TRUE.equals(dryRun)));
	}
}
