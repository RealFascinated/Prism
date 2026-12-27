package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.layout.DashboardPanels;
import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpDashboardOutline;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpPanelOutline;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpVariable;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;

/**
 * Condenses a dashboard into the outline a model reads first: what each panel shows in one line, without the display
 * settings and full queries that fill its context.
 */
public final class DashboardOutlines {

	/**
	 * Builds the outline of a dashboard.
	 *
	 * @param dashboard the stored dashboard
	 * @param includeDefinition whether to attach the full definition
	 * @return the outline
	 */
	public static McpDashboardOutline outline(DashboardResponse dashboard, boolean includeDefinition) {
		JsonNode definition = dashboard.definition();
		List<McpVariable> variables = new ArrayList<>();
		for (JsonNode variable : definition.path("variables")) {
			variables.add(new McpVariable(variable.path("name").asString(), text(variable.path("label")),
				variable.path("property").asString(), variable.has("default") ? variable.get("default") : null,
					text(variable.path("actor_kind"))));
		}
		List<McpPanelOutline> panels = new ArrayList<>();
		for (JsonNode panel : definition.path("panels")) {
			panels.add(panel(panel));
		}
		return new McpDashboardOutline(dashboard.id(), dashboard.name(), dashboard.version(),
			definition.path("schema_version").asInt(), definition.path("time"), text(definition.path("refresh")),
			variables, panels, dashboard.updatedAt(), includeDefinition ? definition : null);
	}

	private static McpPanelOutline panel(JsonNode panel) {
		String type = panel.path("type").asString();
		boolean row = DashboardPanels.ROW.equals(type);
		JsonNode query = panel.path("query");
		return new McpPanelOutline(panel.path("id").asString(), type, panel.path("title").asString(), panel.path("grid"),
			row ? null : event(query), row ? null : summarise(query), row ? panel.path("collapsed").asBoolean() : null);
	}

	/**
	 * The event a query reads: its {@code event_name}, or the value of an equals filter on it.
	 *
	 * @param query a panel query
	 * @return the event name, or {@code null} when the query picks events some other way
	 */
	public static String event(JsonNode query) {
		if (query.has(QueryCompiler.EVENT_FIELD)) {
			return query.path(QueryCompiler.EVENT_FIELD).asString();
		}
		for (JsonNode filter : query.path("filters")) {
			if (QueryCompiler.EVENT_FIELD.equals(filter.path("property").asString())
				&& "eq".equals(filter.path("op").asString())) {
				return filter.path("value").asString();
			}
		}
		return null;
	}

	/**
	 * One line that says what a query computes, like {@code avg(tps) by server, auto}.
	 *
	 * @param query a panel query
	 * @return the summary
	 */
	public static String summarise(JsonNode query) {
		StringBuilder summary = new StringBuilder();
		if ("usage".equals(query.path("source").asString())) {
			summary.append("usage: ");
		}
		if (query.has("metrics")) {
			summary.append(StreamSupport.stream(query.path("metrics").spliterator(), false)
				.map((metric) -> metric.path("key").asString() + "=" + call(metric))
				.collect(Collectors.joining(", ")));
		} else {
			summary.append(call(query));
		}
		if (!query.path("group_by").isEmpty()) {
			summary.append(" by ").append(StreamSupport.stream(query.path("group_by").spliterator(), false)
				.map(JsonNode::asString).collect(Collectors.joining(", ")));
		}
		if (!query.has("metrics") || query.has("interval")) {
			summary.append(", ").append(query.path("interval").asString("auto"));
		}
		int filters = query.path("filters").size();
		if (filters > 0) {
			summary.append(", ").append(filters).append(filters == 1 ? " filter" : " filters");
		}
		if (query.has("cohort")) {
			summary.append(", cohort ").append(query.path("cohort").path(QueryCompiler.EVENT_FIELD).asString());
		}
		if (query.has("inner")) {
			summary.append(", two-stage");
		}
		return summary.toString();
	}

	private static String call(JsonNode aggregator) {
		String aggregation = aggregator.path("aggregation").asString();
		String property = aggregator.path("property").asString("");
		if (property.isEmpty() && Aggregation.usesValue(aggregation)) {
			property = "value";
		}
		return aggregation + "(" + property + ")";
	}

	private static String text(JsonNode node) {
		return node.isMissingNode() || node.isNull() ? null : node.asString();
	}
}
