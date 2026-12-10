package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import cc.fascinated.prism.platform.mcp.dto.McpValidation;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.McpProblems;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.List;
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks a whole dashboard definition without saving it, reporting every problem at once.
 */
@Component
public class ValidateDashboardTool {

	private final AccessService accessService;
	private final DashboardDefinitionValidator validator;
	private final JsonMapper jsonMapper;

	public ValidateDashboardTool(AccessService accessService, DashboardDefinitionValidator validator,
		JsonMapper jsonMapper) {
		this.accessService = accessService;
		this.validator = validator;
		this.jsonMapper = jsonMapper;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "validate_dashboard", description = """
		Checks a complete dashboard definition for a project and returns every problem at once (not only the first), \
		each with a path like panels[1].grid.w, the reason and the guide topic to read. Nothing is saved. \
		valid=true means it can be saved as is. Queries are checked for the project but not run: use preview_panel \
		to see data.""")
	public String validateDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "The definition: schema_version, time, panels and optional variables and refresh; "
			+ "see get_dashboard_schema") Map<String, Object> definition) {
		McpCall call = McpArguments.project(context, project);
		accessService.requireProjectPermission(call.userId(), call.projectId(), ProjectPermission.VIEW);
		List<McpProblem> problems = McpProblems.describe(
			validator.collectProblems(call.projectId(), jsonMapper.valueToTree(definition)));
		return McpJson.write(new McpValidation(problems.isEmpty(), problems));
	}
}
