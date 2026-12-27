package cc.fascinated.prism.analytics.dashboard.migration.step;

import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The query-to-metric conversion shared by the version 6 to 7 and version 8 to 9 steps. It lives here rather than
 * calling the live query model because a historical step must keep producing the same document after the query
 * model changes.
 */
final class FrozenMetrics {

	private static final String METRIC_KEY = "value";

	/**
	 * Replaces the query's bucketed shape with one whole-range metric named {@code value}, and drops the bucketed
	 * fields. The metric takes the inner stage's aggregation and property when the outer aggregation is a {@code sum}
	 * of an inner one, otherwise the query's own. A query with no {@code aggregation} in any stage is left untouched.
	 *
	 * @param query the query to convert in place
	 */
	static void toMetric(ObjectNode query) {
		JsonNode inner = query.path("inner");
		JsonNode source = "sum".equals(query.path("aggregation").asString()) && inner.has("aggregation") ? inner : query;
		if (!source.has("aggregation")) {
			return;
		}
		ObjectNode metric = query.putArray("metrics").addObject();
		metric.put("key", METRIC_KEY);
		metric.set("aggregation", source.path("aggregation"));
		if (source.has("property")) {
			metric.set("property", source.path("property"));
		}
		query.remove(List.of("aggregation", "property", "interval", "inner"));
	}
}
