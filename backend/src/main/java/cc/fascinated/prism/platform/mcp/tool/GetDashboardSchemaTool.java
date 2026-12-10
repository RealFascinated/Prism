package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;

/**
 * Returns the JSON Schema every dashboard definition must follow.
 */
@Component
public class GetDashboardSchemaTool {

	private final DashboardDefinitionValidator validator;

	public GetDashboardSchemaTool(DashboardDefinitionValidator validator) {
		this.validator = validator;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "get_dashboard_schema", description = """
		Returns the JSON Schema (draft 2020-12) of a dashboard definition: every field, allowed value and limit of \
		the current schema_version. The schema covers the shape only; get_dashboard_guide explains how to build \
		queries that work and validate_dashboard checks a definition against both. Takes no arguments.""")
	public String getDashboardSchema(McpTransportContext context) {
		return McpJson.write(validator.schema());
	}
}
