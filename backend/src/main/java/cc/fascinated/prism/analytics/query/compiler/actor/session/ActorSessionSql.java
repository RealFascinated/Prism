package cc.fascinated.prism.analytics.query.compiler.actor.session;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the statements over the sessions that began in the window.
 */
public final class ActorSessionSql {

	/**
	 * The facts of each session, in start order. A column of the statement is named {@code all_} and the fact.
	 */
	private static final List<String> SESSION_FACTS = List.of("starts", "ends", "active", "flags", "streams");

	/**
	 * Builds the read of the plan's actors with the longest connected time first and ties by actor id. An actor without a
	 * session that began in the window, or none whose start was seen, has no row.
	 *
	 * @param plan     the plan, which carries the scope, the window and maybe the one actor
	 * @param scan     the day bounds and pinned revision
	 * @param limit    the most rows to return
	 * @param settings the read guardrails
	 * @return the statement, with a row per actor: its {@code connected_ms} in the window and the facts of all its sessions
	 */
	public static ActorStatement playtime(ActorPlan plan, ActorScan scan, int limit, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("limit", limit);
		ActorRows rows = new ActorRows(plan.place(), plan.streamId()).since("{fromDay:Date}")
			.where(plan.actorId() == null ? null : "actor_id = {actorId:String}")
			.sessionTime("connected_ms", "{reportFromMs:Int64}", "{reportToMs:Int64}");
		SESSION_FACTS.forEach((fact) -> rows.allSessions("all_" + fact, "session_" + fact));
		String sql = rows.sql() + " ORDER BY connected_ms DESC, actor_id ASC LIMIT {limit:UInt64}";
		return new ActorStatement("playtime", sql, Map.copyOf(parameters), settings);
	}
}
