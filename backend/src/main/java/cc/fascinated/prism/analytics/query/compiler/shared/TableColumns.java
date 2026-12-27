package cc.fascinated.prism.analytics.query.compiler.shared;

import static cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors.invalid;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.model.RatePer;
import cc.fascinated.prism.analytics.query.compiler.shared.model.SortDirection;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryOrder;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Validates the columns, order and limit of a table query ({@code metrics} in the request) and the columns of a
 * multi-metric time series ({@code metrics} with an {@code interval}), which events and metrics queries share.
 */
@Component
public class TableColumns {

	/** Checks the {@code property} of one column, which only the compiler of the source knows the rules for. */
	@FunctionalInterface
	public interface PropertyRule {

		void check(Aggregation aggregation, String property, String fieldName);
	}

	public record Column(String key, Aggregation aggregation, String property, RatePer per) {
	}

	public record TablePlan(List<Column> columns, int limit) {
	}

	private static final Pattern METRIC_KEY = Pattern.compile("^[a-z][a-z0-9_]{0,31}$");
	private static final int MAX_COLUMNS = 8;

	private final QueryProperties queryProperties;

	public TableColumns(QueryProperties queryProperties) {
		this.queryProperties = queryProperties;
	}

	/**
	 * Whether a request with {@code metrics} is a time series of several metrics rather than a table: it names an
	 * {@code interval}.
	 *
	 * @param request the request
	 * @return {@code true} for {@code metrics} with an {@code interval}
	 */
	public static boolean isSeries(QueryRequest request) {
		return request.metrics() != null && request.interval() != null;
	}

	/**
	 * Checks the parts of a request that only a table query has.
	 *
	 * @param request      the request, whose {@code metrics} is present
	 * @param groupBy      the validated group-by fields
	 * @param propertyRule the source's rule for a column's property
	 * @return the validated columns in request order and the row limit to read
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the request also gives a
	 * single-metric field, or a metric key, aggregation, property or limit is not acceptable
	 */
	public TablePlan parse(QueryRequest request, List<String> groupBy, PropertyRule propertyRule) {
		rejectSingleMetricFields(request);
		if (request.interval() != null) {
			throw invalid("interval cannot be used with metrics; a table has one row per group");
		}
		if (request.minInterval() != null) {
			throw invalid("min_interval cannot be used with metrics; a table has one row per group");
		}
		List<Column> columns = parseColumns(request, groupBy, propertyRule);
		if (request.limit() != null && (request.limit() < 1 || request.limit() > queryProperties.maxGroups())) {
			throw invalid("limit must be between 1 and " + queryProperties.maxGroups());
		}
		return new TablePlan(columns, request.limit() == null ? queryProperties.maxGroups() : request.limit());
	}

	/**
	 * Checks the parts of a request that only a multi-metric time series has.
	 *
	 * @param request      the request, whose {@code metrics} and {@code interval} are present
	 * @param groupBy      the validated group-by fields
	 * @param propertyRule the source's rule for a column's property
	 * @return the validated columns in request order
	 */
	public List<Column> parseSeries(QueryRequest request, List<String> groupBy, PropertyRule propertyRule) {
		rejectSingleMetricFields(request);
		if (request.orderBy() != null || request.limit() != null) {
			throw invalid("order_by and limit cannot be used with metrics and interval; use group_by to split the series");
		}
		return parseColumns(request, groupBy, propertyRule);
	}

	private static void rejectSingleMetricFields(QueryRequest request) {
		if (request.aggregation() != null || request.property() != null) {
			throw invalid("aggregation and property cannot be used with metrics; give each column its own aggregation");
		}
		if (request.inner() != null) {
			throw invalid("inner cannot be used with metrics");
		}
		if (request.per() != null) {
			throw invalid("per cannot be used with metrics; give each rate metric its own per");
		}
	}

	private List<Column> parseColumns(QueryRequest request, List<String> groupBy, PropertyRule propertyRule) {
		List<QueryMetric> requested = request.metrics();
		if (requested.isEmpty() || requested.size() > MAX_COLUMNS) {
			throw invalid("metrics needs 1 to " + MAX_COLUMNS + " entries");
		}
		List<Column> columns = new ArrayList<>();
		Set<String> keys = new HashSet<>();
		for (int index = 0; index < requested.size(); index++) {
			QueryMetric metric = requested.get(index);
			String field = "metrics[" + index + "]";
			if (metric == null) {
				throw invalid(field + " cannot be null");
			}
			if (metric.key() == null || !METRIC_KEY.matcher(metric.key()).matches()) {
				throw invalid(field + ".key must be lowercase letters, digits and underscores, starting with a letter, at most 32 characters");
			}
			if (!keys.add(metric.key())) {
				throw invalid(field + ".key " + metric.key() + " is used twice");
			}
			if (groupBy.contains(metric.key())) {
				throw invalid(field + ".key " + metric.key() + " is also a group_by field");
			}
			Aggregation aggregation = WireNamed.parse(Aggregation.class, metric.aggregation(), field + ".aggregation");
			propertyRule.check(aggregation, metric.property(), field + ".property");
			columns.add(new Column(metric.key(), aggregation, metric.property(),
				RatePer.require(aggregation, metric.per(), field + ".per")));
		}
		return columns;
	}

	/**
	 * Builds the {@code ORDER BY} list of a table query over the columns {@code m0}, {@code m1}, ... and
	 * {@code group0}, ...: the requested order, then the remaining groups so ties are stable.
	 *
	 * @param request the request
	 * @param columns the validated columns
	 * @param groupBy the group-by fields
	 * @return the SQL list, without the keyword
	 */
	public String order(QueryRequest request, List<Column> columns, List<String> groupBy) {
		String orderColumn = QueryColumns.metricAlias(0);
		String direction = SortDirection.DESC.sql();
		if (request.orderBy() != null) {
			QueryOrder order = request.orderBy();
			orderColumn = null;
			for (int index = 0; index < columns.size(); index++) {
				if (columns.get(index).key().equals(order.by())) {
					orderColumn = QueryColumns.metricAlias(index);
				}
			}
			if (orderColumn == null && order.by() != null && groupBy.contains(order.by())) {
				orderColumn = QueryColumns.groupAlias(groupBy.indexOf(order.by()));
			}
			if (orderColumn == null) {
				throw invalid("order_by.by must be a metric key or a group_by field");
			}
			direction = WireNamed.parse(SortDirection.class, order.direction() == null ? "desc" : order.direction(),
				"order_by.direction").sql();
		}
		List<String> orderBy = new ArrayList<>();
		orderBy.add(orderColumn + " " + direction + " NULLS LAST");
		for (int index = 0; index < groupBy.size(); index++) {
			if (!QueryColumns.groupAlias(index).equals(orderColumn)) {
				orderBy.add(QueryColumns.groupAlias(index));
			}
		}
		return String.join(", ", orderBy);
	}
}
