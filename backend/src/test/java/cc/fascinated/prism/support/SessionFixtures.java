package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Builds session intervals and writes {@code actor_sessions} versions straight into ClickHouse, so a test can place a
 * stored version at any revision and time without running a publication. Times are fixed offsets from {@link #BASE},
 * so no test depends on the current date.
 */
public final class SessionFixtures {

	/** A fixed instant (2027-01-15) that every test timestamp is relative to. */
	public static final long BASE = 1_800_000_000_000L;
	public static final String KIND = "actor";
	/** Long enough that no TTL can expire a test row, whatever the wall clock says. */
	public static final int RETENTION_DAYS = 3650;
	/** The test kind's rules: one lifecycle stream keyed by server, with join, heartbeat and quit events. */
	public static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(), List.of(), null);

	/** The newest version of every key is picked before the end filter, since an older version may have ended later. */
	private static final String VISIBLE_SESSIONS = "SELECT * FROM (SELECT toString(scope) AS scope_name, partition_key, "
		+ "publish_revision, superseded, toUnixTimestamp64Milli(started_at) AS started_ms, "
		+ "toUnixTimestamp64Milli(ended_at) AS ended_ms, close_reason FROM actor_sessions "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND publish_revision <= {revision:UInt64} AND started_at < fromUnixTimestamp64Milli({to:Int64}) "
		+ "ORDER BY actor_id, scope, partition_key, started_at, publish_revision DESC "
		+ "LIMIT 1 BY actor_id, scope, partition_key, started_at) "
		+ "WHERE superseded = 0 AND ended_ms > {from:Int64} ORDER BY started_ms, partition_key";

	/**
	 * Builds an actor-scope session connected for one range, closed by a quit.
	 *
	 * @param startOffset the first millisecond, relative to {@link #BASE}
	 * @param endOffset the end, relative to {@link #BASE}
	 * @return the session
	 */
	public static SessionInterval quitSession(long startOffset, long endOffset) {
		return new SessionInterval("join", Scope.ACTOR, "", BASE + startOffset, BASE + endOffset,
			List.of(new Range(BASE + startOffset, BASE + endOffset)), List.of(), CloseReason.QUIT, false, 0L,
			Map.of("label", "main"), List.of());
	}

	/**
	 * The publication target of one actor of the test kind at a revision.
	 *
	 * @param projectId the project
	 * @param actorId the actor
	 * @param revision the revision the versions are written at
	 * @return the target
	 */
	public static SessionDiff.Target target(UUID projectId, String actorId, long revision) {
		return new SessionDiff.Target(projectId, KIND, actorId, revision, RETENTION_DAYS, BASE + revision);
	}

	/**
	 * Publishes one actor's session, closed by a quit, as revision 1 of that actor's versions.
	 *
	 * @param client the ClickHouse client
	 * @param project the project the actor belongs to
	 * @param kind the actor kind
	 * @param actorId the actor
	 * @param startMillis the session's first millisecond, in epoch millis
	 * @param lengthMillis the session's length in milliseconds
	 * @param watermarkMillis the publication time, in epoch millis
	 */
	public static void publishQuitSession(Client client, UUID project, String kind, String actorId, long startMillis,
		long lengthMillis, long watermarkMillis) {
		SessionInterval visit = quitSession(startMillis - BASE, startMillis + lengthMillis - BASE);
		SessionDiff.Target target = new SessionDiff.Target(project, kind, actorId, 1L, RETENTION_DAYS, watermarkMillis);
		insertStoredSessions(client, SessionDiff.diff(target, List.of(visit), List.of()));
	}

	/**
	 * Lists the sessions of one kind that overlap a window, as they stand at a pinned revision: each session's newest
	 * version at or below the revision, unless that version is a tombstone.
	 *
	 * @param client the ClickHouse client
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param pinnedRevision the revision the read is pinned to
	 * @param from the window start, in epoch milliseconds (inclusive)
	 * @param to the window end, in epoch milliseconds (exclusive)
	 * @return the visible versions, ordered by start and partition
	 */
	public static List<VisibleSession> visibleSessions(Client client, UUID projectId, String actorKind,
		long pinnedRevision, long from, long to) {
		return client.queryAll(VISIBLE_SESSIONS, Map.of("projectId", projectId.toString(), "actorKind", actorKind,
				"revision", pinnedRevision, "from", from, "to", to)).stream()
			.map((record) -> new VisibleSession(Scope.valueOf(record.getString("scope_name").toUpperCase(Locale.ROOT)),
				record.getString("partition_key"), record.getLong("publish_revision"), record.getLong("started_ms"),
				record.getLong("ended_ms"), CloseReason.valueOf(record.getString("close_reason").toUpperCase(Locale.ROOT))))
			.toList();
	}

	public record VisibleSession(Scope scope, String partitionKey, long publishRevision, long startAt, long endAt,
		CloseReason closeReason) {
	}

	/**
	 * Inserts session versions exactly as given, including tombstones and any revision. Nothing is inserted for an empty
	 * list.
	 *
	 * @param client the ClickHouse client
	 * @param rows the versions to store
	 */
	public static void insertStoredSessions(Client client, List<SessionRow> rows) {
		if (rows.isEmpty()) {
			return;
		}
		String values = rows.stream().map(SessionFixtures::valueTuple).collect(Collectors.joining(", "));
		client.execute("INSERT INTO actor_sessions (project_id, actor_kind, actor_id, stream_id, scope, partition_key, "
			+ "publish_revision, superseded, started_at, ended_at, written_at, connected_ranges, active_ranges, "
			+ "active_ms, close_reason, left_censored, estimated, incomplete, context, retention_days) "
			+ SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES " + values)
			.join();
	}

	private static String valueTuple(SessionRow row) {
		return "(" + String.join(", ", quote(row.projectId().toString()), quote(row.actorKind()), quote(row.actorId()), quote(row.streamId()),
			quote(row.scope().wireValue()), quote(row.partitionKey()), Long.toString(row.publishRevision()),
			flag(row.superseded()), timestamp(row.startAt()),
			timestamp(row.endAt()), timestamp(row.writtenAt()),
			ranges(row.connectedRanges()), ranges(row.activeRanges()), Long.toString(row.activeMs()),
			quote(row.closeReason().wireValue()), flag(row.leftCensored()), flag(row.estimated()),
			flag(row.incomplete()), "CAST(" + quote(contextJson(row.context())) + " AS JSON)",
			Integer.toString(row.retentionDays())) + ")";
	}

	private static String timestamp(long epochMillis) {
		return quote(ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(epochMillis)));
	}

	private static String ranges(List<Range> ranges) {
		return ranges.stream().map((range) -> "(" + range.start() + "," + range.end() + ")")
			.collect(Collectors.joining(",", "[", "]"));
	}

	private static String contextJson(Map<String, String> context) {
		return context.entrySet().stream().map((entry) -> "\"" + entry.getKey() + "\":\"" + entry.getValue() + "\"")
			.collect(Collectors.joining(",", "{", "}"));
	}

	private static String flag(boolean value) {
		return value ? "1" : "0";
	}

	private static String quote(String value) {
		return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
	}
}
