package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScope;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * SQL pieces that the actor compilers share: literals, conditions over raw events and the parameters every statement
 * binds.
 */
public final class ActorSql {

	/** Length of the weekly rolling window, in days. */
	public static final int WEEK_DAYS = 7;

	/** Length of the monthly rolling window, in days. */
	public static final int MONTH_DAYS = 30;

	/** The events every actor statement may read: those of the kind the pinned revision contains. */
	public static final String EVENTS = "events WHERE " + ActorPins.KIND
		+ " AND actor_id != '' AND ingest_group <= {ingestCursor:UInt64}";

	/** The group that holds every resolved entrant; churn is only reported for it. */
	public static final String ALL_GROUP = "all";

	/**
	 * Builds the settings actor statements run under. They read all rows of a kind at one place, so column statistics cannot
	 * save them any work, and reading those takes longer than some of the statements.
	 *
	 * @param properties the read guardrails
	 * @return new settings
	 */
	public static QuerySettings settings(QueryProperties properties) {
		return ClickHouseQuerySettings.withoutStatistics(ClickHouseQuerySettings.guardrails(properties));
	}

	/**
	 * Builds the filter that keeps the events of some names.
	 *
	 * @param names the event names; empty means no filter
	 * @return the filter with its leading {@code AND}, or an empty string
	 */
	public static String nameFilter(List<String> names) {
		if (names.isEmpty()) {
			return "";
		}
		return " AND event_name IN (" + literals(names) + ")";
	}

	/**
	 * @param values the values
	 * @return them as a list of SQL string literals
	 */
	public static String literals(List<String> values) {
		return values.stream().map(ClickHouseSql::literal).collect(Collectors.joining(", "));
	}

	/**
	 * Builds the filter that keeps the events of a stretch of time.
	 *
	 * @param from  the inclusive start, a SQL number of epoch milliseconds
	 * @param until the exclusive end
	 * @return the filter with its leading {@code AND}
	 */
	public static String between(String from, String until) {
		return " AND timestamp >= fromUnixTimestamp64Milli(" + from + ") AND timestamp < fromUnixTimestamp64Milli(" + until + ")";
	}

	/**
	 * Reads an event property as text. The key is validated by the compiler before it reaches this method.
	 *
	 * @param key the property key
	 * @return the SQL expression for the property's text
	 */
	public static String propertyText(String key) {
		return "toString(properties.`" + key + "`)";
	}

	/**
	 * Builds the partition condition over raw events: the partition's own events, plus the proxied events a proxy routed to
	 * one of the partition's alternate names. The two branches are the only OR in the condition.
	 *
	 * @param plan the plan, for the partition key, value and alternate names
	 * @return an {@code AND} filter, or an empty string when the query selects every partition
	 */
	public static String partitionFilter(ActorPlan plan) {
		if (plan.partitionValue() == null) {
			return "";
		}
		String ownEvents = propertyText(plan.partitionKey()) + " = {partitionValue:String}";
		if (plan.partitionNames().isEmpty()) {
			return " AND " + ownEvents;
		}
		return " AND (" + ownEvents + " OR " + propertyText(ServerScope.SERVER_NAME_PROPERTY) + " IN ("
			+ literals(plan.partitionNames()) + "))";
	}

	/**
	 * Builds the parameters every statement of a plan binds. Days are {@code Date} strings and instants are epoch
	 * milliseconds, which the statements convert with {@code fromUnixTimestamp64Milli}.
	 *
	 * @param plan the plan
	 * @param scan the day bounds
	 * @return the parameters, unmodifiable
	 */
	public static Map<String, Object> parameters(ActorPlan plan, ActorScan scan) {
		Map<String, Object> parameters = scanParameters(plan.projectId(), plan.kind(), plan.partitionValue(), scan);
		parameters.put("fromDay", scan.firstDay().toString());
		parameters.put("lastDay", scan.lastDay().toString());
		parameters.put("reportFromMs", UtcDays.startMillis(scan.firstReadDay()));
		parameters.put("reportToMs", UtcDays.startMillis(scan.lastDay().plusDays(1)));
		if (plan.acquisitionValue() != null && plan.acquisitionValue().present()) {
			parameters.put("acquisitionValue", plan.acquisitionValue().value());
		}
		if (plan.streamId() != null) {
			parameters.put("streamId", plan.streamId());
		}
		if (plan.actorId() != null) {
			parameters.put("actorId", plan.actorId());
		}
		return Map.copyOf(parameters);
	}

	/**
	 * Builds the parameters {@link ActorRows} and {@link #EVENTS} need.
	 *
	 * @param projectId      the authorized project
	 * @param kind           the actor kind
	 * @param partitionValue the selected partition, or {@code null} for every partition
	 * @param scan           the day bounds and pinned revision
	 * @return a new map
	 */
	public static Map<String, Object> scanParameters(UUID projectId, String kind, String partitionValue, ActorScan scan) {
		Map<String, Object> parameters = scan.pins().parameters(projectId, kind);
		parameters.put("scanFrom", scan.scanFrom().toString());
		parameters.put("relationEnd", scan.relationEnd().toString());
		parameters.put("scanFromMs", UtcDays.startMillis(scan.scanFrom()));
		parameters.put("horizonMs", scan.receiptUntil().toEpochMilli());
		if (partitionValue != null) {
			parameters.put("partitionValue", partitionValue);
		}
		return parameters;
	}
}
