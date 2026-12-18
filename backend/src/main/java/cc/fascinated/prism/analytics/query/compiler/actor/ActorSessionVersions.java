package cc.fascinated.prism.analytics.query.compiler.actor;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Builds the relation of visible sessions that the presence and retention statements read. A session key is an actor,
 * partition and start; its newest version at the pinned revision wins, and a winner that is a tombstone hides the session.
 * The winner is picked by one hash aggregation, so the table is read once and nothing is sorted.
 */
final class ActorSessionVersions {

	/**
	 * Builds a CTE with one row per visible session.
	 *
	 * @param name          the CTE name
	 * @param scope         {@code actor} for the network's rows, {@code partition} for a server's rows
	 * @param extraFilter   an {@code AND} filter on the table's own columns, or an empty string
	 * @param untilParameter the Int64 parameter holding the exclusive end of the start times, in epoch milliseconds
	 * @param columns       the {@code actor_sessions} columns to carry from the winning version
	 * @return the CTE, yielding {@code actor_id}, {@code partition_key}, {@code started_at} and the carried columns
	 */
	static String visible(String name, String scope, String extraFilter, String untilParameter, List<String> columns) {
		String carried = columns.isEmpty() ? "" : ", " + String.join(", ", columns);
		String unpacked = IntStream.range(0, columns.size())
			.mapToObj((index) -> ", tupleElement(winner, " + (index + 2) + ") AS " + columns.get(index))
			.reduce("", String::concat);
		return name + " AS (SELECT actor_id, partition_key, started_at" + unpacked + " FROM ("
			+ "SELECT actor_id, partition_key, started_at, argMax(tuple(superseded" + carried + "), publish_revision) AS winner "
			+ "FROM actor_sessions WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND publish_revision <= {revision:UInt64} AND scope = '" + scope + "'" + extraFilter + " "
			+ "AND started_at >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND started_at < fromUnixTimestamp64Milli({" + untilParameter + ":Int64}) "
			+ "GROUP BY actor_id, partition_key, started_at HAVING tupleElement(winner, 1) = 0))";
	}
}
