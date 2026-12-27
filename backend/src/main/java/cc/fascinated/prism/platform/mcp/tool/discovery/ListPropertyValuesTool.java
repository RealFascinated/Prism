package cc.fascinated.prism.platform.mcp.tool.discovery;

import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.QueryService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.McpPaging;
import cc.fascinated.prism.platform.mcp.auth.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
public class ListPropertyValuesTool {

	private final QueryService queryService;
	private final QueryProperties queryProperties;

	public ListPropertyValuesTool(QueryService queryService, QueryProperties queryProperties) {
		this.queryService = queryService;
		this.queryProperties = queryProperties;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_property_values", description = """
		Lists the values a property had on recent events (the last 7 days), most frequent first, each with how many \
		events carry it. Use it to pick filter values and variable defaults instead of guessing. key is a property \
		from list_event_properties, or actor_id, which needs actorKind: the kind of the actors. Returns items and \
		nextCursor (pass it as cursor for the next page).""")
	public String listPropertyValues(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Property key from list_event_properties, or actor_id") String key,
		@McpToolParam(description = "Only values starting with this text", required = false) String prefix,
		@McpToolParam(description = "Only look at this event, from list_event_names", required = false) String eventName,
		@McpToolParam(description = "Kind of the actors (such as generic); required with actor_id", required = false) String actorKind,
		@McpToolParam(description = "Values per page, 1 to 50, default 20", required = false) Integer limit,
		@McpToolParam(description = "nextCursor of the previous page", required = false) String cursor) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(McpPaging.slice(queryService.propertyValues(call.userId(), call.projectId(), key,
			eventName, prefix, queryProperties.suggestionMaxLimit(), actorKind).values(), limit, cursor));
	}
}
