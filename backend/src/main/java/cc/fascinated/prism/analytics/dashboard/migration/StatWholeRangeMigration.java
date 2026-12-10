package cc.fascinated.prism.analytics.dashboard.migration;

import cc.fascinated.prism.analytics.query.compiler.Aggregation;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 8 to 9: a stat panel that adds up or averages buckets that cannot be added up becomes a whole-range
 * {@code metrics} query.
 * <p>
 * A stat with {@code reduce} {@code sum} or {@code avg} over anything but a {@code count} or {@code sum} aggregation
 * (unique counts, averages, percentiles, latest), or over a two-stage {@code inner} query, showed a wrong number: an
 * actor was counted once per bucket, an average of averages ignored how many events each had. The aggregation and
 * {@code property} become the one metric {@code value} over the whole range, and {@code interval} and {@code inner} are
 * dropped, the same conversion {@link PieMetricMigration} makes. A metric cannot express {@code inner}, so when the
 * outer aggregation is a {@code sum} of an inner one the inner aggregation and property become the metric and
 * otherwise the inner stage is lost. The panel keeps its {@code reduce}, which only decides whether the viewer shows a
 * change against the previous period. Stats with {@code first}, {@code last}, {@code min} or {@code max} pick one
 * bucket and are left alone.
 */
@Component
public class StatWholeRangeMigration implements DashboardMigration {

	private static final String METRIC_KEY = "value";
	private static final Set<String> SUMMING_REDUCES = Set.of("sum", "avg");

	@Override
	public int fromVersion() {
		return 8;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			if (panel instanceof ObjectNode panelObject && "stat".equals(panel.path("type").asString())
				&& panel.path("query") instanceof ObjectNode query && !query.has("metrics")
				&& SUMMING_REDUCES.contains(panel.path("display").path("reduce").asString())
				&& (query.has("inner") || !Aggregation.isAdditive(query.path("aggregation").asString()))) {
				toMetric(query);
			}
		}
	}

	private static void toMetric(ObjectNode query) {
		JsonNode inner = query.path("inner");
		boolean useInner = "sum".equals(query.path("aggregation").asString()) && inner.has("aggregation");
		JsonNode source = useInner ? inner : query;
		ObjectNode metric = query.putArray("metrics").addObject();
		metric.put("key", METRIC_KEY);
		metric.set("aggregation", source.path("aggregation"));
		if (source.has("property")) {
			metric.set("property", source.path("property"));
		}
		query.remove(List.of("aggregation", "property", "interval", "inner"));
	}
}
