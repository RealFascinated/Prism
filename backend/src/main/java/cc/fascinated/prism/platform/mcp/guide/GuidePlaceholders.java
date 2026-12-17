package cc.fascinated.prism.platform.mcp.guide;

import cc.fascinated.prism.analytics.dashboard.layout.LayoutSizes;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorFamily;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.FilterOperator;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.SortDirection;
import cc.fascinated.prism.analytics.query.compiler.metric.UsageMetric;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;

/**
 * The values behind the {@code {{name}}} placeholders of the guide. Every enumeration and limit is read from the code
 * or the live schema, so the guide cannot list a value the validator no longer accepts.
 */
final class GuidePlaceholders {

	/**
	 * Builds every placeholder value.
	 *
	 * @param schema the dashboard JSON Schema
	 * @param queryProperties the query limits
	 * @return the values by placeholder name
	 */
	static Map<String, String> build(JsonNode schema, QueryProperties queryProperties) {
		Map<String, String> values = new LinkedHashMap<>();
		values.put("schema_version", String.valueOf(DashboardMigrator.CURRENT_VERSION));
		values.put("grid_columns", String.valueOf(LayoutSizes.GRID_COLUMNS));
		values.put("panel_types", schemaList(schema, "/properties/panels/items/properties/type/enum"));
		values.put("refresh_options", schemaList(schema, "/properties/refresh/enum"));
		values.put("formats", schemaList(schema, "/$defs/valueFormat/enum"));
		values.put("colors", schemaList(schema, "/$defs/thresholds/items/properties/color/enum"));
		values.put("threshold_ops", schemaList(schema, "/$defs/thresholds/items/properties/op/enum"));
		values.put("reduce_options", schemaList(schema, "/$defs/display/properties/reduce/enum"));
		values.put("legend_options", schemaList(schema, "/$defs/display/properties/legend/enum"));
		values.put("color_scale_options", schemaList(schema, "/$defs/display/properties/color_scale/enum"));
		values.put("show_values_options", schemaList(schema, "/$defs/display/properties/show_values/enum"));
		values.put("value_format_options", schemaList(schema, "/$defs/display/properties/value_format/enum"));
		values.put("query_sources", schemaList(schema, "/$defs/query/properties/source/enum"));
		values.put("max_variables", schema.at("/properties/variables/maxItems").asString());
		values.put("max_metrics", schema.at("/$defs/query/properties/metrics/maxItems").asString());
		values.put("max_thresholds", schema.at("/$defs/thresholds/maxItems").asString());
		values.put("aggregation_names", list(Aggregation.values(), Aggregation::wireName));
		values.put("outer_aggregations", QueryCompiler.outerAggregationNames().stream()
			.map(name -> "`" + name + "`").collect(Collectors.joining(", ")));
		values.put("aggregations", aggregationTable());
		values.put("filter_operators", list(FilterOperator.values(), FilterOperator::wireName));
		values.put("intervals", list(QueryInterval.values(), QueryInterval::wireName));
		values.put("sort_directions", list(SortDirection.values(), SortDirection::wireName));
		values.put("usage_properties", list(UsageMetric.values(), UsageMetric::wireName));
		values.put("actor_metrics_daily", actorMetrics(ActorFamily.DAILY));
		values.put("actor_metrics_cohort", actorMetrics(ActorFamily.COHORT));
		values.put("actor_metrics_session", actorMetrics(ActorFamily.SESSION));
		values.put("actor_metrics_lifecycle", actorMetrics(ActorFamily.LIFECYCLE));
		values.put("actor_horizon_max", String.valueOf(ActorQueryCompiler.MAX_HORIZON_DAYS));
		values.put("actor_max_cohort_probes", String.valueOf(queryProperties.maxCohortProbes()));
		values.put("actor_max_distribution_days", String.valueOf(queryProperties.maxDistributionDays()));
		values.put("actor_metrics_unavailable", Arrays.stream(ActorMetric.values())
			.filter((metric) -> !metric.available())
			.map((metric) -> "`" + metric.wireName() + "`")
			.collect(Collectors.joining(", ")));
		values.put("max_group_by", String.valueOf(queryProperties.maxGroupBy()));
		values.put("max_filters", String.valueOf(queryProperties.maxFilters()));
		values.put("max_in_values", String.valueOf(queryProperties.maxInValues()));
		values.put("max_value_buckets", String.valueOf(queryProperties.maxValueBuckets()));
		values.put("max_groups", String.valueOf(queryProperties.maxGroups()));
		values.put("max_buckets", String.valueOf(queryProperties.maxBuckets()));
		values.put("max_time_range_days", String.valueOf(queryProperties.maxTimeRange().toDays()));
		return values;
	}

	/**
	 * @return the metrics of one actor query shape that the query path computes, as code spans
	 */
	private static String actorMetrics(ActorFamily family) {
		return Arrays.stream(ActorMetric.values())
			.filter((metric) -> metric.family() == family && metric.available())
			.map((metric) -> "`" + metric.wireName() + "`")
			.collect(Collectors.joining(", "));
	}

	private static String schemaList(JsonNode schema, String pointer, String... excluded) {
		JsonNode values = schema.at(pointer);
		if (!values.isArray()) {
			throw new IllegalStateException("The dashboard schema has no list at " + pointer);
		}
		return StreamSupport.stream(values.spliterator(), false).map(JsonNode::asString)
			.filter((value) -> !List.of(excluded).contains(value)).map((value) -> "`" + value + "`")
			.collect(Collectors.joining(", "));
	}

	private static <E> String list(E[] constants, Function<E, String> name) {
		return Arrays.stream(constants).map((constant) -> "`" + name.apply(constant) + "`")
			.collect(Collectors.joining(", "));
	}

	private static String aggregationTable() {
		StringBuilder table = new StringBuilder("| Aggregation | Takes `property` | Empty bucket |\n|---|---|---|\n");
		for (Aggregation aggregation : Aggregation.values()) {
			String property = aggregation.usesValue() ? "optional, numeric (default: the event value)"
				: aggregation == Aggregation.UNIQUE ? "required, any property" : "no";
			table.append("| `").append(aggregation.wireName()).append("` | ").append(property).append(" | ")
				.append(aggregation.zeroFilled() ? "0" : "no value").append(" |\n");
		}
		return table.toString().stripTrailing();
	}
}
