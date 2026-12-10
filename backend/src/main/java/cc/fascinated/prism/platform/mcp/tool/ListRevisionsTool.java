package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionPage;
import cc.fascinated.prism.analytics.dashboard.service.DashboardRevisionService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.dto.McpPage;
import cc.fascinated.prism.platform.mcp.dto.McpRevisionSummary;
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
 * Lists the saved history of a dashboard.
 */
@Component
public class ListRevisionsTool {

	private final DashboardRevisionService revisionService;

	public ListRevisionsTool(DashboardRevisionService revisionService) {
		this.revisionService = revisionService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_revisions", description = """
		Lists a dashboard's saved revisions, newest first, without their definitions. number is what get_revision \
		takes. restoredFrom is set when the revision came from restoring an older one. Returns items and nextCursor \
		(pass it as cursor for the next page).""")
	public String listRevisions(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "Revisions per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		DashboardRevisionPage page = revisionService.list(call.userId(), call.projectId(),
			McpArguments.uuid(dashboard, "dashboard"), cursor, McpPaging.limit(limit));
		return McpJson.write(new McpPage<>(page.revisions().stream().map((revision) -> new McpRevisionSummary(
			revision.number(), revision.name(), revision.createdAt(), revision.authorName(), revision.restoredFrom()))
			.toList(), page.nextCursor()));
	}
}
