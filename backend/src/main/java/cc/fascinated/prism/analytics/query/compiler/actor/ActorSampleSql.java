package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.HashMap;
import java.util.Map;

/**
 * Builds the numeric sample statement: the values of one event property in the window, grouped by the first touch of
 * their actor. The acquisition relation is joined on the actor ID inside ClickHouse, and an actor with no recorded value
 * falls into the Unknown group rather than being dropped.
 */
public final class ActorSampleSql {

	private ActorSampleSql() {
	}

	/**
	 * Builds the sample statement. It returns one row per group with the group's known flag and value, its distinct actor
	 * count, its sample count and the median and 95th percentile of the values.
	 *
	 * @param eventName the sampled event; bound as a parameter
	 * @param property  the sampled property, already checked to be a numeric key the pack declares
	 * @param dimension the acquisition dimension the groups come from
	 * @param plan      the plan, which carries the kind and project
	 * @param scan      the day bounds and the pinned revision
	 * @param settings  the read guardrails
	 * @return the statement
	 */
	public static ActorStatement statement(String eventName, String property, String dimension, ActorPlan plan,
		ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("sampleEventName", eventName);
		String sql = "WITH acquisition AS (" + ActorAcquisitionSql.relation(dimension, scan) + "), "
			+ "samples AS (SELECT actor_id, accurateCastOrNull(properties." + ClickHouseSql.quoteIdentifier(property)
			+ ", 'Float64') AS sample_value FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND event_name = {sampleEventName:String} "
			+ "AND timestamp >= fromUnixTimestamp64Milli({reportFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64}) AND actor_id != ''"
			+ ActorSql.partitionFilter(plan) + ") "
			+ "SELECT toUInt8(a.has_state = 1 AND a.present = 1) AS group_known, "
			+ "if(a.has_state = 1 AND a.present = 1, a.value, '') AS group_value, "
			+ "uniqExact(s.actor_id) AS actors, count() AS samples, "
			+ "quantileExact(0.5)(s.sample_value) AS p50, quantileExact(0.95)(s.sample_value) AS p95 "
			+ "FROM samples AS s LEFT JOIN acquisition AS a ON a.actor_id = s.actor_id "
			+ "WHERE s.sample_value IS NOT NULL "
			+ "GROUP BY group_known, group_value ORDER BY group_known DESC, samples DESC";
		return new ActorStatement("sample_" + property, sql, Map.copyOf(parameters), settings);
	}
}
