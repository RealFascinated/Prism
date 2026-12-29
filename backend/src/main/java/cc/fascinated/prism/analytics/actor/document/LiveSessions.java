package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.document.TrackedSession.Key;
import cc.fascinated.prism.analytics.actor.tile.Varints;
import cc.fascinated.prism.common.persistence.SqlArrays;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The active time of the sessions that still run, in {@code actor_live}. It grows with every heartbeat, so it is kept
 * outside the document of the actor.
 */
@Repository
public class LiveSessions {

	private static final String NEWEST = "SELECT DISTINCT ON (scope, partition_key, actor_id, started_at) scope, "
		+ "partition_key, actor_id, started_at, active FROM actor_live WHERE build = ? AND revision <= ? %s"
		+ "ORDER BY scope, partition_key, actor_id, started_at, revision DESC";
	private static final String INSERT = "INSERT INTO actor_live (scope, partition_key, actor_id, started_at, active, build, "
		+ "revision) SELECT added.*, ?, ? FROM unnest(?::smallint[], ?::text[], ?::text[], ?::bigint[], ?::bytea[]) AS added";

	private final JdbcTemplate jdbcTemplate;

	public LiveSessions(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * A session that still runs.
	 *
	 * @param actorId whose it is
	 * @param key     the session
	 * @param active  its active ranges as pairs of start and end, null once it does not run any more
	 */
	public record LiveSession(String actorId, Key key, long[] active) {
	}

	/**
	 * Lists what changed about running sessions.
	 *
	 * @param before the actor as it was last written
	 * @param after  the actor as it is now
	 * @param target receives the changes
	 */
	public static void addChanges(ActorDocument before, ActorDocument after, List<LiveSession> target) {
		for (ActorPlaceDocument place : before.places()) {
			ActorPlaceDocument now = after.place(place.key());
			PlaceSessions written = place.sessions();
			PlaceSessions sessions = now == null ? PlaceSessions.NONE : now.sessions();
			for (int session = 0; written != sessions && session < written.size(); session++) {
				if (written.isLive(session)) {
					int found = Arrays.binarySearch(sessions.starts(), written.starts()[session]);
					if (found < 0 || !sessions.isLive(found)) {
						target.add(new LiveSession(after.actorId(), new Key(place.key(), written.starts()[session]), null));
					}
				}
			}
		}
		for (ActorPlaceDocument place : after.places()) {
			ActorPlaceDocument written = before.place(place.key());
			PlaceSessions sessions = place.sessions();
			PlaceSessions known = written == null ? PlaceSessions.NONE : written.sessions();
			for (int session = 0; known != sessions && session < sessions.size(); session++) {
				if (!sessions.isLive(session)) {
					continue;
				}
				int found = Arrays.binarySearch(known.starts(), sessions.starts()[session]);
				if (found < 0 || !known.isLive(found)
					|| !sessions.hasSameActivity(session, known, found)) {
					target.add(new LiveSession(after.actorId(), new Key(place.key(), sessions.starts()[session]),
						sessions.activeOf(session)));
				}
			}
		}
	}

	/**
	 * @param build    the replay everything of the kind comes from
	 * @param revision the published revision to read
	 * @param actorIds the actors to read, null for all of them
	 * @return their running sessions
	 */
	public List<LiveSession> read(long build, long revision, Collection<String> actorIds) {
		List<Object> arguments = new ArrayList<>(List.of(build, revision));
		if (actorIds != null) {
			arguments.add(actorIds.toArray(String[]::new));
		}
		List<LiveSession> sessions = new ArrayList<>();
		jdbcTemplate.query(NEWEST.formatted(actorIds == null ? "" : "AND actor_id = ANY(?) "), (row) -> {
			byte[] active = row.getBytes(5);
			if (active != null) {
				sessions.add(new LiveSession(row.getString(3),
					new Key(new PlaceKey(row.getInt(1), row.getString(2), ""), row.getLong(4)), Varints.decodeAscending(active)));
			}
		}, arguments.toArray());
		return sessions;
	}

	/**
	 * @return the builds with a session that still runs
	 */
	public List<Long> buildsWithSessions() {
		return jdbcTemplate.queryForList("SELECT DISTINCT build FROM (SELECT DISTINCT ON (build, scope, partition_key, "
			+ "actor_id, started_at) build, active IS NOT NULL AS running FROM actor_live ORDER BY build, scope, "
			+ "partition_key, actor_id, started_at, revision DESC) AS newest WHERE running", Long.class);
	}

	/**
	 * Stores changes, within the transaction that publishes them.
	 *
	 * @param build    the replay everything of the kind comes from
	 * @param revision the revision that publishes them
	 * @param sessions the changed sessions
	 */
	public void write(long build, long revision, List<LiveSession> sessions) {
		if (sessions.isEmpty()) {
			return;
		}
		jdbcTemplate.update(INSERT, (statement) -> {
			statement.setLong(1, build);
			statement.setLong(2, revision);
			statement.setArray(3, SqlArrays.of(statement, "smallint", sessions, (session) -> session.key().place().scope()));
			statement.setArray(4, SqlArrays.of(statement, "text", sessions, (session) -> session.key().place().partitionKey()));
			statement.setArray(5, SqlArrays.of(statement, "text", sessions, LiveSession::actorId));
			statement.setArray(6, SqlArrays.of(statement, "bigint", sessions, (session) -> session.key().startedAt()));
			statement.setArray(7, SqlArrays.of(statement, "bytea", sessions, (session) ->
				session.active() == null ? null : Varints.encodeAscending(session.active())));
		});
	}

	/**
	 * Deletes versions that a newer one replaced for every reader, and sessions that ended for every reader.
	 *
	 * @param build        the replay everything of the kind comes from
	 * @param readableFrom the oldest revision that can still be read
	 */
	public void deleteReplaced(long build, long readableFrom) {
		jdbcTemplate.update("""
			DELETE FROM actor_live WHERE build = ? AND ctid = ANY(ARRAY(
				SELECT stored FROM (SELECT ctid AS stored, revision, active, lead(revision) OVER (PARTITION BY scope, partition_key,
					actor_id, started_at ORDER BY revision) AS replaced_by FROM actor_live WHERE build = ?) AS versions
				WHERE replaced_by <= ? OR (replaced_by IS NULL AND active IS NULL AND revision <= ?)))""",
			build, build, readableFrom, readableFrom);
	}

	/**
	 * @return every build versions are stored of
	 */
	public List<Long> builds() {
		return jdbcTemplate.queryForList("SELECT DISTINCT build FROM actor_live", Long.class);
	}

	/**
	 * @param build a build nothing is read from any more
	 */
	public void deleteBuild(long build) {
		jdbcTemplate.update("DELETE FROM actor_live WHERE build = ?", build);
	}
}
