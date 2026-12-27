package cc.fascinated.prism.analytics.query.compiler.shared;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;

/**
 * Reads reductions of events from {@code events_hourly}, which keeps one row per project, event name and hour with the
 * event count, value count, value sum, value minimum and maximum and the first and last event time.
 * <p>
 * A series bucket of an hour or more is made of whole hours, so the rollup alone answers it. A table covers an exact
 * range, so only its whole hours come from the rollup and the part hours at either end are read from {@code events};
 * both sides are reduced to the same partial columns and combined by one outer reduction, which gives the numbers a
 * single scan of {@code events} would.
 */
final class RollupSql {

	private static final long HOUR_MILLIS = Duration.ofHours(1).toMillis();
	private static final String ROLLUP_TIME_RANGE = "hour >= fromUnixTimestamp64Milli({rollupFrom:Int64}) AND hour < fromUnixTimestamp64Milli({rollupTo:Int64})";
	private static final String HEAD_TIME_RANGE = "(timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({rollupFrom:Int64}))";
	private static final String TAIL_TIME_RANGE = "(timestamp >= fromUnixTimestamp64Milli({rollupTo:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64}))";

	/** The query parameter holding where the whole hours read from the rollup start. */
	static final String ROLLUP_FROM = "rollupFrom";

	/** The query parameter holding where the whole hours read from the rollup end. */
	static final String ROLLUP_TO = "rollupTo";

	/**
	 * The whole hours of a table range that the rollup answers.
	 *
	 * @param fromMillis start of the first whole hour, epoch milliseconds
	 * @param toMillis   end of the last whole hour (exclusive), epoch milliseconds
	 */
	record WholeHours(long fromMillis, long toMillis) {
	}

	/**
	 * The partial results the two sides of a table query agree on. Each is a state that adds up, or merges, across the
	 * raw rows of the range edges and the rollup rows of its whole hours.
	 */
	private enum Partial {

		COUNT("p_count", "count()", "sum(event_count)"),
		VALUE_SUM("p_sum", "ifNull(sum(value), 0)", "sum(value_sum)"),
		VALUE_COUNT("p_values", "countIf(value IS NOT NULL)", "sum(value_count)"),
		VALUE_MIN("p_min", "min(value)", "min(value_min)"),
		VALUE_MAX("p_max", "max(value)", "max(value_max)"),
		FIRST("p_first", "if(count() = 0, NULL, min(timestamp))", "min(first_at)"),
		LAST("p_last", "if(count() = 0, NULL, max(timestamp))", "max(last_at)"),
		NAMES("p_names", "uniqCombinedStateIf(event_name, event_name != '')", "uniqCombinedStateIf(event_name, event_name != '')");

		private final String column;
		private final String rawExpression;
		private final String rollupExpression;

		Partial(String column, String rawExpression, String rollupExpression) {
			this.column = column;
			this.rawExpression = rawExpression;
			this.rollupExpression = rollupExpression;
		}
	}

	/**
	 * Tells whether the rollup holds what a reduction needs: the plain aggregations of the event value, first and last
	 * seen, and the distinct count of {@code event_name}, whose rollup row exists exactly when the name occurred in the
	 * hour. Anything over a property or an actor is not in the rollup.
	 *
	 * @param aggregation the aggregation
	 * @param property    the property it reduces, or {@code null} for the event value
	 * @return whether the rollup can answer it
	 */
	static boolean canReduce(Aggregation aggregation, String property) {
		return property == null ? aggregation.rollupCapable()
			: aggregation == Aggregation.UNIQUE && QueryCompiler.EVENT_FIELD.equals(property);
	}

	/**
	 * The reduction of the rollup rows of one series bucket and group.
	 *
	 * @param aggregation an aggregation {@link #canReduce} accepts
	 * @return the SQL expression
	 */
	static String seriesMetric(Aggregation aggregation) {
		return switch (aggregation) {
			case COUNT -> "toInt64(sum(event_count))";
			case RATE -> "sum(event_count)";
			case SUM -> "sum(value_sum)";
			case AVG -> "if(sum(value_count) = 0, NULL, sum(value_sum) / sum(value_count))";
			case MIN -> "min(value_min)";
			case MAX -> "max(value_max)";
			case FIRST_SEEN -> "toUnixTimestamp64Milli(min(first_at))";
			case LAST_SEEN -> "toUnixTimestamp64Milli(max(last_at))";
			case UNIQUE -> "toInt64(uniqCombinedIf(event_name, event_name != ''))";
			default -> throw new IllegalStateException("unsupported aggregation: " + aggregation);
		};
	}

	/**
	 * Splits a table range into the whole hours the rollup answers. Hours that start before {@code completeFromMillis}
	 * are left to the raw table, since the rollup drops an hour whole while the events of its later part are still stored.
	 *
	 * @param fromMillis         start of the range, epoch milliseconds
	 * @param toMillis           end of the range (exclusive), epoch milliseconds
	 * @param completeFromMillis the first instant from which every hour of the rollup is complete
	 * @return the whole hours, or {@code null} when the range holds none
	 */
	static WholeHours wholeHours(long fromMillis, long toMillis, long completeFromMillis) {
		long first = Math.max(Math.ceilDiv(fromMillis, HOUR_MILLIS) * HOUR_MILLIS, completeFromMillis);
		long last = Math.floorDiv(toMillis, HOUR_MILLIS) * HOUR_MILLIS;
		return first < last ? new WholeHours(first, last) : null;
	}

	/**
	 * The reduction that combines the partial columns of a table query into the value of a column.
	 *
	 * @param aggregation an aggregation {@link #canReduce} accepts
	 * @return the SQL expression over the partial columns
	 */
	static String tableMetric(Aggregation aggregation) {
		return switch (aggregation) {
			case COUNT -> "toInt64(sum(" + Partial.COUNT.column + "))";
			case RATE -> "sum(" + Partial.COUNT.column + ")";
			case SUM -> "sum(" + Partial.VALUE_SUM.column + ")";
			case AVG -> "if(sum(" + Partial.VALUE_COUNT.column + ") = 0, NULL, sum(" + Partial.VALUE_SUM.column + ") / sum("
				+ Partial.VALUE_COUNT.column + "))";
			case MIN -> "min(" + Partial.VALUE_MIN.column + ")";
			case MAX -> "max(" + Partial.VALUE_MAX.column + ")";
			case FIRST_SEEN -> "if(sum(" + Partial.COUNT.column + ") = 0, NULL, toUnixTimestamp64Milli(min("
				+ Partial.FIRST.column + ")))";
			case LAST_SEEN -> "if(sum(" + Partial.COUNT.column + ") = 0, NULL, toUnixTimestamp64Milli(max("
				+ Partial.LAST.column + ")))";
			case UNIQUE -> "toInt64(uniqCombinedMerge(" + Partial.NAMES.column + "))";
			default -> throw new IllegalStateException("unsupported aggregation: " + aggregation);
		};
	}

	/**
	 * Builds the subquery a table query reduces: the partial columns of the range's part hours from {@code events} and
	 * of its whole hours from {@code events_hourly}, one row per group and side.
	 *
	 * @param aggregations the aggregation of every column of the table
	 * @param grouped      whether the table has one row per event name
	 * @param scope        the project and event condition every row must meet
	 * @param conditions   the compiled filters, which only read {@code event_name}
	 * @param range        the range of the table, whose bounds are the query parameters {@code from} and {@code to}
	 * @param wholeHours   the whole hours of the range, whose bounds are the parameters {@link #ROLLUP_FROM} and
	 *                     {@link #ROLLUP_TO}
	 * @return the SQL of the subquery, in parentheses, with the group column {@code group0} when grouped
	 */
	static String tableSource(List<Aggregation> aggregations, boolean grouped, String scope, List<String> conditions,
		QueryWindow range, WholeHours wholeHours) {
		Set<Partial> partials = EnumSet.noneOf(Partial.class);
		for (Aggregation aggregation : aggregations) {
			partials.addAll(partialsOf(aggregation));
		}
		List<String> edges = new ArrayList<>();
		if (range.fromMillis() < wholeHours.fromMillis()) {
			edges.add(HEAD_TIME_RANGE);
		}
		if (wholeHours.toMillis() < range.toMillis()) {
			edges.add(TAIL_TIME_RANGE);
		}
		String rollup = partialSelect(partials, grouped, true, "events_hourly", scope, ROLLUP_TIME_RANGE, conditions);
		if (edges.isEmpty()) {
			return "(\n" + rollup + "\n)";
		}
		String raw = partialSelect(partials, grouped, false, "events", scope,
			edges.size() == 1 ? edges.getFirst() : "(" + String.join(" OR ", edges) + ")", conditions);
		return "(\n" + raw + "\nUNION ALL\n" + rollup + "\n)";
	}

	private static Set<Partial> partialsOf(Aggregation aggregation) {
		return switch (aggregation) {
			case COUNT, RATE -> EnumSet.of(Partial.COUNT);
			case SUM -> EnumSet.of(Partial.VALUE_SUM);
			case AVG -> EnumSet.of(Partial.VALUE_SUM, Partial.VALUE_COUNT);
			case MIN -> EnumSet.of(Partial.VALUE_MIN);
			case MAX -> EnumSet.of(Partial.VALUE_MAX);
			case FIRST_SEEN -> EnumSet.of(Partial.COUNT, Partial.FIRST);
			case LAST_SEEN -> EnumSet.of(Partial.COUNT, Partial.LAST);
			case UNIQUE -> EnumSet.of(Partial.NAMES);
			default -> throw new IllegalStateException("unsupported aggregation: " + aggregation);
		};
	}

	private static String partialSelect(Set<Partial> partials, boolean grouped, boolean fromRollup, String table,
		String scope, String timeCondition, List<String> conditions) {
		List<String> select = new ArrayList<>();
		if (grouped) {
			select.add(QueryCompiler.EVENT_FIELD + " AS " + QueryColumns.groupAlias(0));
		}
		for (Partial partial : partials) {
			select.add((fromRollup ? partial.rollupExpression : partial.rawExpression) + " AS " + partial.column);
		}
		List<String> where = new ArrayList<>();
		where.add(scope);
		if (timeCondition != null) {
			where.add(timeCondition);
		}
		where.addAll(conditions);
		return "SELECT " + String.join(", ", select) + "\nFROM " + table + "\nWHERE " + String.join(" AND ", where)
			+ (grouped ? "\nGROUP BY " + QueryColumns.groupAlias(0) : "");
	}
}
