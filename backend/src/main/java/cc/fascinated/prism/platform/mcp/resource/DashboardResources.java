package cc.fascinated.prism.platform.mcp.resource;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.guide.DashboardGuide;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.stereotype.Component;

/**
 * The dashboard guide and schema as MCP resources, for clients that read resources instead of calling tools. They
 * return exactly what {@code get_dashboard_guide} and {@code get_dashboard_schema} return.
 */
@Component
public class DashboardResources {

	private final DashboardGuide guide;
	private final DashboardDefinitionValidator validator;

	public DashboardResources(DashboardGuide guide, DashboardDefinitionValidator validator) {
		this.guide = guide;
		this.validator = validator;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpResource(name = "dashboard_guide_topic", uri = "prism://guide/{topic}", mimeType = "text/markdown", description = """
		One topic of the dashboard guide. Topics: see get_dashboard_guide; start with overview and workflow.""")
	public String guideTopic(McpTransportContext context, String topic) {
		return guide.read(topic);
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpResource(name = "dashboard_schema", uri = "prism://schema/dashboard", mimeType = "application/schema+json", description = """
		The JSON Schema (draft 2020-12) of a dashboard definition.""")
	public String dashboardSchema(McpTransportContext context) {
		return McpJson.write(validator.schemaDocument());
	}
}
