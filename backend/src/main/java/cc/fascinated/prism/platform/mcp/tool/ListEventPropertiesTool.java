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
 * Lists the property keys events carry, with their value types.
 */
@Component
public class ListEventPropertiesTool {

	private final PropertyRegistryService registryService;
	private final RegistryProperties registryProperties;

	public ListEventPropertiesTool(PropertyRegistryService registryService, RegistryProperties registryProperties) {
		this.registryService = registryService;
		this.registryProperties = registryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_event_properties", description = """
		Lists the property keys seen on events, ordered by event name then key. Each has types: string, number, \
		boolean or array (several when senders mix types). Only number properties can be summed, averaged or \
		used for percentiles; group by string properties. Pass event_name to see one event's keys. New keys can take \
		a few minutes to appear. Returns items and nextCursor (pass it as cursor for the next page).""")
	public String listEventProperties(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Only keys of this event, from list_event_names", required = false) String eventName,
		@McpToolParam(description = "Keys per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(
			registryService.listProperties(call.userId(), call.projectId(), eventName, registryProperties.maxLimit()),
			limit, cursor));
	}
}
