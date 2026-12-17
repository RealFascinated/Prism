package cc.fascinated.prism.platform.mcp.prompt;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.stereotype.Component;

/**
 * Ready-made instructions that walk a model through the dashboard workflow, so a user can start a build or a review
 * from a client's prompt picker.
 */
@Component
public class DashboardPrompts {

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpPrompt(name = "build_dashboard", description = "Build a dashboard for a goal, step by step.")
	public String buildDashboard(McpTransportContext context,
		@McpArg(name = "goal", description = "What the dashboard should show", required = true) String goal) {
		return """
			Build a Prism dashboard for this goal: %s

			Follow this order and do not skip steps:
			1. list_projects to find the project id. Ask which project to use if it is not clear.
			2. Discover the data: list_event_names, then list_event_properties for the events you need, and \
			list_property_values for keys you filter or group by. For metrics use list_metrics, then \
			list_metric_labels and list_label_values. For counts of people or actors (active, new, retained, \
			sessions) use list_actor_kinds, which gives the kinds and streams an actors query may use. For a Minecraft project, use list_servers for the ids of the servers a server label can take. Use only \
			event names, metrics, property keys and labels these tools returned, and only the kinds list_actor_kinds \
			returned. If something the goal needs does not exist, say so instead of inventing it.
			3. Read the guide: get_dashboard_guide topics overview, workflow, queries and recipes, and others as \
			needed.
			4. Write each panel and check it with preview_panel. Fix panels that return no data or problems.
			5. Call create_dashboard (or edit_dashboard on an existing dashboard) with dryRun=true, read the \
			result and fix any problems.
			6. Repeat the same call without dryRun to save. When editing, pass the version you just read from \
			get_dashboard as expectedVersion.
			7. Tell the user what you built and anything you could not build.""".formatted(goal);
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpPrompt(name = "review_dashboard", description = "Review an existing dashboard and suggest fixes.")
	public String reviewDashboard(McpTransportContext context, @McpArg(name = "dashboard",
		description = "The dashboard to review: its name or id", required = true) String dashboard) {
		return """
			Review the Prism dashboard %s.

			1. list_projects and list_dashboards to find it, then get_dashboard with includeDefinition=true.
			2. Read the get_dashboard_guide topics pitfalls and queries.
			3. validate_dashboard the definition, and check every query panel with preview_panel. Compare event \
			names and property keys with list_event_names and list_event_properties, and metrics and labels with \
			list_metrics and list_metric_labels; never assume a name exists.
			4. Report problems in order of impact: empty or wrong panels, layout gaps, unclear titles or formats.
			5. Do not change anything unless the user asks. If they do, use edit_dashboard with dryRun=true first \
			and always pass the version you read as expectedVersion.""".formatted(dashboard);
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_READ)
	@McpPrompt(name = "instrument_service", description = "Add Prism metrics to a service with the Java or TypeScript client.")
	public String instrumentService(McpTransportContext context,
		@McpArg(name = "service", description = "The service or code to instrument, and its language", required = true) String service) {
		return """
			Add Prism metrics to this service: %s

			1. Read the get_dashboard_guide topics instrumenting and metrics before writing code.
			2. Decide what to measure: counters for things that happen (requests, errors), gauges for current \
			levels (queue size, memory), histograms for durations and sizes. Label only by values with few \
			possible values (route template, status class); never by ids, urls with parameters or timestamps.
			3. Use the Java or TypeScript client snippets from the instrumenting topic, with snake_case metric \
			names and units in the name (http_latency_ms, memory_bytes).
			4. If the project already has metrics, check list_metrics and get_metric_cardinality so you reuse \
			names and do not push a metric toward the series limit.
			5. Tell the user what you instrumented and which dashboard panels would use it.""".formatted(service);
	}
}
