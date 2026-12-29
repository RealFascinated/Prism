package cc.fascinated.prism.analytics.query.compiler.actor.session;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.Map;

public final class PlayerActivitySql {

	private static final String EVENTS = " FROM " + ActorSql.EVENTS + " AND actor_id = {actorId:String}"
		+ ActorSql.between("{start:Int64}", "{end:Int64}");

	/**
	 * Builds the statement that sums up a player's events. Heartbeats are most of all events, so only those of the hours
	 * the player was seen in are read, bound as {@code seenHours}: no other hour has a heartbeat of the player.
	 *
	 * @param parameters what the statement binds
	 * @param settings   the read guardrails
	 * @return the statement, which returns one row
	 */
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
			""" + EVENTS + " AND (event_name IN ('network.join','network.switch','player.join','player.death','player.vote') "
			+ "OR event_name IN ('network.heartbeat','player.heartbeat') "
			+ "AND toUnixTimestamp(toStartOfHour(timestamp)) IN {seenHours:Array(Int64)})";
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
