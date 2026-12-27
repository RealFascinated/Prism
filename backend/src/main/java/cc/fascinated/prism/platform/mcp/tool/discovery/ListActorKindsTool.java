package cc.fascinated.prism.platform.mcp.tool.discovery;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.dto.McpActorKinds;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.auth.RequiresScope;
import cc.fascinated.prism.tenancy.project.service.ProjectService;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

@Component
public class ListActorKindsTool {

	/** The available metric names of each family, in family order, so an actors query can be checked against them. */
	private static final Map<String, List<String>> METRIC_FAMILIES = Arrays.stream(ActorMetric.values())
		.collect(Collectors.groupingBy((metric) -> metric.family().name().toLowerCase(Locale.ROOT),
			LinkedHashMap::new, Collectors.mapping(ActorMetric::wireName, Collectors.toList())));

	private final ActorKindService actorKindService;
	private final ProjectService projectService;

	public ListActorKindsTool(ActorKindService actorKindService, ProjectService projectService) {
		this.actorKindService = actorKindService;
		this.projectService = projectService;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpTool(name = "list_actor_kinds", description = """
		Lists the actor kinds a project enables, with its pack (the project type), the metric names of each family an \
		actors query can use (metricFamilies), and each kind's published rules: streams (their id and the events that \
		open, keep and close a session), partition key, acquisition dimensions and activity events. Run this before \
		writing an actors query: actor_kind, stream, acquisition_dimension and the partition filter must be ones listed \
		here, and each metric must appear in metricFamilies. pending true means a newer set of rules waits to be rebuilt; \
		the rules shown still apply. Returns pack, metricFamilies and kinds, each kind with kind, label, revision, \
		pending, receiptUntil (null until the kind is built) and rules.""")
	public String listActorKinds(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project) {
		McpCall call = McpArguments.project(context, project);
		String pack = projectService.getProject(call.userId(), call.projectId()).type();
		return McpJson.write(new McpActorKinds(pack, METRIC_FAMILIES,
			actorKindService.listKinds(call.userId(), call.projectId())));
	}
}
