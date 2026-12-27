package cc.fascinated.prism.analytics.query.compiler.actor.session;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;

public final class PlayerActivitySql {

	public static final int MAX_VISITS = 5000;

	public static ActorStatement sessions(ActorPlan plan, ActorScan scan, long from, long to, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("start", from);
		parameters.put("end", to);
		parameters.put("limit", MAX_VISITS + 1);
		List<String> columns = List.of("ended_at", "connected_ranges", "active_ranges", "stream_id", "close_reason",
			"estimated", "incomplete", "left_censored");
		String filter = " AND actor_id = {actorId:String}";
		String sql = "WITH " + ActorSessionVersions.visible("sessions", "actor", filter, "scanFromMs", "end", columns)
			+ ", " + ActorSessionVersions.visible("visits", "partition", filter, "scanFromMs", "end", columns)
			+ """
			 SELECT partition_key, toUnixTimestamp64Milli(started_at) AS joined, toUnixTimestamp64Milli(ended_at) AS ended,
				stream_id, close_reason, estimated, incomplete,
				arrayFlatten(arrayMap(r -> [toInt64(r.1), toInt64(r.2)], connected_ranges)) AS connected,
				arrayFlatten(arrayMap(r -> [toInt64(r.1), toInt64(r.2)], active_ranges)) AS active
			FROM (SELECT * FROM sessions UNION ALL SELECT * FROM visits)
			WHERE left_censored = 0 AND (ended > {start:Int64} OR joined >= {start:Int64})
			ORDER BY joined DESC, partition_key LIMIT {limit:UInt64}
			""";
		return new ActorStatement("player_sessions", sql, parameters, settings);
	}

	private static final String EVENTS = """
		FROM events WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id = {actorId:String}
		AND timestamp >= fromUnixTimestamp64Milli({start:Int64}) AND timestamp < fromUnixTimestamp64Milli({end:Int64})
		AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})
		""";

	public static ActorStatement statistics(Map<String, Object> parameters, QuerySettings settings) {
		String sql = """
			WITH accurateCastOrNull(properties.ping_ms, 'Float64') AS ping,
				event_name IN ('network.heartbeat', 'player.heartbeat') AND ping BETWEEN 0 AND 60000 AS measured
			SELECT countIf(event_name = 'player.death') AS deaths, countIf(event_name = 'player.vote') AS votes,
				countIf(event_name = 'network.switch') AS switches,
				avgOrNullIf(ping, measured) AS average_ping, maxOrNullIf(ping, measured) AS peak_ping,
				argMaxIf(toString(properties.country), timestamp, event_name = 'network.join') AS country,
				argMaxIf(toString(properties.platform), timestamp, event_name = 'network.join') AS platform,
				argMaxIf(toString(properties.version), timestamp, event_name = 'network.join') AS protocol,
				argMaxIf(toString(properties.client_brand), timestamp, event_name = 'network.join') AS brand,
				argMinIf(toString(properties.join_host), timestamp, event_name = 'network.join') AS host,
				topKIf(1)(toString(properties.damage_type), event_name = 'player.death')[1] AS cause,
				topKIf(1)(toString(properties.site), event_name = 'player.vote')[1] AS site,
				groupUniqArray(20)(toString(properties.player_name)) AS names,
				arraySort(groupUniqArrayIf(toString(toDate(timestamp, 'UTC')), event_name = 'player.vote')) AS vote_days
			""" + EVENTS + " AND event_name IN ('network.join','network.switch','player.join','player.death','player.vote',"
			+ "'network.heartbeat','player.heartbeat')";
		return new ActorStatement("player_statistics", sql, parameters, settings);
	}

	public static ActorStatement recent(Map<String, Object> parameters, QuerySettings settings) {
		String sql = """
			SELECT toUnixTimestamp64Milli(timestamp) AS time_ms, event_name, toString(properties.server) AS server,
				multiIf(event_name = 'player.death', concat(toString(properties.damage_type), ' · ', toString(properties.world)),
					event_name = 'player.vote', toString(properties.site),
					event_name = 'network.switch', concat(toString(properties.from_server), ' → ', toString(properties.to_server)),
					event_name = 'network.join', toString(properties.join_host), NULL) AS detail
			""" + EVENTS + """
			AND event_name IN ('network.join','network.switch','network.quit','player.join','player.quit','player.death','player.vote')
			ORDER BY timestamp DESC, event_name LIMIT 20
			""";
		return new ActorStatement("player_events", sql, parameters, settings);
	}
}
