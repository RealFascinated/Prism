package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.guide.DashboardGuide;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Serves the dashboard guide.
 */
@Component
public class GetDashboardGuideTool {

	private final DashboardGuide guide;

	public GetDashboardGuideTool(DashboardGuide guide) {
		this.guide = guide;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "get_dashboard_guide", description = """
		Returns the dashboard guide as Markdown: how panels, queries, filters, layout and display settings work, \
		with complete examples that are checked against the validator. Without a topic it returns the list of \
		topics with one line each. Read overview and workflow first, then the topics you need (recipes has a \
		complete panel for common goals).""")
	public String getDashboardGuide(McpTransportContext context,
		@McpToolParam(description = "A topic from the index; leave out for the index", required = false) String topic) {
		return guide.read(topic);
	}
}
