package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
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
 * Lists the event names a project has received, so a panel only ever queries an event that exists.
 */
@Component
public class ListEventNamesTool {

	private final PropertyRegistryService registryService;
	private final RegistryProperties registryProperties;

	public ListEventNamesTool(PropertyRegistryService registryService, RegistryProperties registryProperties) {
		this.registryService = registryService;
		this.registryProperties = registryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_event_names", description = """
		Lists the event names seen in a project, in alphabetical order, with when each was first and last seen. Run \
		this before writing any query: event_name must be one of these, never a guess. New names can take a few \
		minutes to appear. Returns items and nextCursor (pass it as cursor for the next page).""")
	public String listEventNames(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Only names starting with this text, ignoring case", required = false) String prefix,
		@McpToolParam(description = "Names per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(
			registryService.listEventNames(call.userId(), call.projectId(), prefix, registryProperties.maxLimit()),
			limit, cursor));
	}
}
