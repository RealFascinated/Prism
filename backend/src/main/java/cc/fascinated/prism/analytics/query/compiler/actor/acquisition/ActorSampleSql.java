package cc.fascinated.prism.analytics.query.compiler.actor.acquisition;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorPlace;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.HashMap;
import java.util.Map;

/**
 * Builds the numeric sample statement: the values of one event property in the window, grouped by the first touch of
 * their actor. The acquisition relation is joined on the actor ID inside ClickHouse, and an actor with no recorded value
 * falls into the Unknown group rather than being dropped. Samples of an actor with the same value are counted before
 * the join, so it sees each pair of actor and value once.
 */
public final class ActorSampleSql {

	/**
	 * Builds the sample statement. It returns the largest groups by sample count, with each group's known flag and value,
	 * its distinct actor count, its sample count and the median and 95th percentile of the values. The Unknown group is
	 * always returned; every row carries {@code total_groups}, the number of groups before the cap, so the caller can tell
	 * whether groups were left out. Groups with equal counts are ordered by value.
	 *
	 * @param eventName the sampled event; bound as a parameter
	 * @param property  the sampled property, already checked to be a numeric key the pack declares
	 * @param dimension the acquisition dimension the groups come from
	 * @param maxGroups the most known groups to return
	 * @param plan      the plan, which carries the kind and project
	 * @param scan      the day bounds and the pinned revision
	 * @param settings  the read guardrails
	 * @return the statement
	 */
	public static ActorStatement statement(String eventName, String property, String dimension, int maxGroups,
		ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("sampleEventName", eventName);
		parameters.put("maxGroups", maxGroups);
		String sql = "WITH acquisition AS (" + new ActorRows(ActorPlace.EVERYWHERE, null).touch("touch", dimension).sql() + "), "
			+ "samples AS (SELECT actor_id, accurateCastOrNull(properties." + ClickHouseSql.quoteIdentifier(property)
			+ ", 'Float64') AS sample_value, count() AS repeats FROM "
			+ ActorSql.EVENTS + " AND event_name = {sampleEventName:String}"
			+ ActorSql.between("{reportFromMs:Int64}", "{reportToMs:Int64}") + ActorSql.partitionFilter(plan) + " GROUP BY actor_id, sample_value), "
			+ "grouped AS (SELECT toUInt8(" + ActorAcquisitionSql.hasValue("a.touch") + ") AS group_known, "
			+ ActorAcquisitionSql.value("a.touch") + " AS group_value, "
			+ "toInt64(uniqExact(s.actor_id)) AS actors, toInt64(sum(s.repeats)) AS samples, "
			+ percentile("0.5") + " AS p50, " + percentile("0.05") + " AS p95 "
			+ "FROM samples AS s LEFT JOIN acquisition AS a ON a.actor_id = s.actor_id "
			+ "WHERE s.sample_value IS NOT NULL GROUP BY group_known, group_value) "
			+ "SELECT group_known, group_value, actors, samples, p50, p95, total_groups FROM ("
			+ "SELECT *, row_number() OVER (PARTITION BY group_known ORDER BY samples DESC, group_value ASC) AS group_rank, "
			+ "toInt64(count() OVER ()) AS total_groups FROM grouped) "
			+ "WHERE group_known = 0 OR group_rank <= {maxGroups:UInt64} "
			+ "ORDER BY group_known DESC, samples DESC, group_value ASC";
		return new ActorStatement("sample_" + property, sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Finds the value that a share of the samples lies above. It ranks from the highest value down because a weighted
	 * quantile that ranks upwards takes the lower of two middle values, where every other percentile takes the higher one.
	 */
	private static String percentile(String shareAbove) {
		return "-quantileExactWeighted(" + shareAbove + ")(-s.sample_value, s.repeats)";
	}
}
