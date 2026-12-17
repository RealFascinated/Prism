package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Lists the actor kinds a project enables, with the rules an actors query must match.
 */
@Component
public class ListActorKindsTool {

	private final ActorKindService actorKindService;

	public ListActorKindsTool(ActorKindService actorKindService) {
		this.actorKindService = actorKindService;
	}

	/**
	 * Answers {@code list_actor_kinds} with each enabled kind and its published rules.
	 *
	 * @param context the MCP transport context, which carries the caller
	 * @param project the project id from {@code list_projects}
	 * @return the kinds as a JSON array
	 */
	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_actor_kinds", description = """
		Lists the actor kinds a project enables, each with its published rules: streams (their id and the join and \
		heartbeat events that make an actor active), partition key, acquisition dimensions and activity events. Run \
		this before writing an actors query: actor_kind, stream, acquisition_dimension and the partition filter must \
		be ones listed here. pending true means a newer set of rules waits to be rebuilt; the rules shown still apply. \
		Returns a JSON array of kinds, with kind, label, revision, pending and receiptUntil (null until the kind is built).""")
	public String listActorKinds(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project) {
		McpCall call = McpArguments.project(context, project);
		return McpJson.write(actorKindService.listKinds(call.userId(), call.projectId()));
	}
}
