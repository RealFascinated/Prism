package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads {@code actor_sessions} at a pinned revision. A session key resolves to its newest version at or below the pinned
 * revision, and a superseded version hides the session. Every query binds the project and the actor kind, and no query
 * takes SQL from its caller.
 * <p>
 * The window filter on {@code started_at} runs before the newest-version pick, because the key contains it and every
 * version of a session shares it. The end filter runs after the pick: an older version may have ended later than the
 * newest one, and only the newest one describes the session.
 */
@Component
public class SessionReader {

	/** The columns of a version, with the JSON-encoded ranges and attributes the reader decodes. */
	private static final String VERSION_COLUMNS = "project_id, actor_kind, actor_id, stream_id, toString(scope) AS scope_name, "
		+ "partition_key, publish_revision, toUInt64(superseded) AS superseded_flag, "
		+ "toUnixTimestamp64Milli(started_at) AS started_ms, toUnixTimestamp64Milli(ended_at) AS ended_ms, "
		+ "toUnixTimestamp64Milli(written_at) AS written_ms, "
		+ "toJSONString(arrayMap(item -> [tupleElement(item, 1), tupleElement(item, 2)], connected_ranges)) "
		+ "AS connected_json, "
		+ "toJSONString(arrayMap(item -> [tupleElement(item, 1), tupleElement(item, 2)], active_ranges)) AS active_json, "
		+ "active_ms, close_reason, toUInt64(left_censored) AS left_censored_flag, "
		+ "toUInt64(estimated) AS estimated_flag, toUInt64(incomplete) AS incomplete_flag, "
		+ "toJSONString(context) AS context_json, retention_days";

	/** The newest version of every key the filter admits, tombstones included. */
	private static String newestVersions(String filter) {
		return "SELECT " + VERSION_COLUMNS + " FROM actor_sessions "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String}" + filter
			+ " ORDER BY actor_id, scope, partition_key, started_at, publish_revision DESC "
			+ "LIMIT 1 BY actor_id, scope, partition_key, started_at";
	}

	private static final String VISIBLE_FILTER = " AND publish_revision <= {revision:UInt64} "
		+ "AND started_at < fromUnixTimestamp64Milli({to:Int64})";
	private static final String CARRY_IN_FILTER = " AND publish_revision <= {revision:UInt64} "
		+ "AND started_at < fromUnixTimestamp64Milli({from:Int64})";
	private static final String REVISION_FILTER = " AND publish_revision <= {revision:UInt64}";
	private static final String OPEN_ACTORS = "SELECT DISTINCT actor_id FROM (" + newestVersions(REVISION_FILTER) + ") "
		+ "WHERE superseded_flag = 0 AND close_reason IN ('open', 'pending') ORDER BY actor_id";
	private static final String ACTORS_FILTER = " AND actor_id IN {actorIds:Array(String)}";
	private static final String VISIBLE_SESSIONS = "SELECT * FROM (" + newestVersions(VISIBLE_FILTER) + ") "
		+ "WHERE superseded_flag = 0 AND ended_ms > {from:Int64} ORDER BY started_ms, partition_key";
	private static final String CARRY_IN_MAX_END = "SELECT count() AS visible_count, max(ended_ms) AS max_end_ms "
		+ "FROM (" + newestVersions(CARRY_IN_FILTER) + ") WHERE superseded_flag = 0";
	private static final String NEWEST_OF_ACTORS = "SELECT * FROM (" + newestVersions(ACTORS_FILTER) + ") "
		+ "ORDER BY actor_id, started_ms, partition_key";
	/** The most actors one read of stored versions names, which bounds the rows it holds at once. */
	private static final int ACTORS_PER_READ = 500;
	/**
	 * The most actor ID characters one read names. The IDs travel as a query parameter, so this keeps the request well
	 * under ClickHouse's URI limit even when every ID is as long as ingest allows.
	 */
	private static final int ACTOR_ID_CHARS_PER_READ = 64 * 1024;

	private final Client client;
	private final ObjectMapper objectMapper;

	/**
	 * Creates the reader.
	 *
	 * @param client the default ClickHouse client
	 * @param objectMapper decodes the JSON-encoded ranges and attributes
	 */
	public SessionReader(Client client, ObjectMapper objectMapper) {
		this.client = client;
		this.objectMapper = objectMapper;
	}

	/**
	 * Lists the sessions of one kind that overlap a window, as they stand at a pinned revision. A session that ends at
	 * {@code from} does not overlap it.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param actorKind the actor kind
	 * @param pinnedRevision the published revision the caller pinned
	 * @param from the window start, in epoch milliseconds (inclusive)
	 * @param to the window end, in epoch milliseconds (exclusive)
	 * @return the visible versions, ordered by start and partition
	 */
	public List<SessionRow> visibleSessions(UUID projectId, String actorKind, long pinnedRevision, long from, long to) {
		return client.queryAll(VISIBLE_SESSIONS, Map.of("projectId", projectId.toString(), "actorKind", actorKind,
				"revision", pinnedRevision, "from", from, "to", to)).stream()
			.map((record) -> toRow(record, projectId, actorKind)).toList();
	}

	/**
	 * Finds where the sessions that began before a window end: the latest end among the sessions visible at a pinned
	 * revision that start before {@code from}. A query uses it to know whether activity carries into the window.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param actorKind the actor kind
	 * @param pinnedRevision the published revision the caller pinned
	 * @param from the window start, in epoch milliseconds
	 * @return the latest end, or empty when no session began before the window
	 */
	public Optional<Instant> carryInMaxEnd(UUID projectId, String actorKind, long pinnedRevision, long from) {
		GenericRecord row = client.queryAll(CARRY_IN_MAX_END, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "revision", pinnedRevision, "from", from)).getFirst();
		if (row.getLong("visible_count") == 0) {
			return Optional.empty();
		}
		return Optional.of(Instant.ofEpochMilli(row.getLong("max_end_ms")));
	}

	/**
	 * Lists the newest stored version of every session of several actors, tombstones included, at any revision, in one
	 * query. Publication compares these with the replay, so a session already superseded is recognised as such.
	 *
	 * @param projectId the project the actors belong to
	 * @param actorKind the actor kind
	 * @param actorIds the actors, at most one batch of {@link #readBatches}
	 * @return the newest version of each session key, grouped by actor and ordered by start and partition; an actor
	 *         with no stored session is absent
	 */
	public Map<String, List<SessionRow>> newestVersionsOfActors(UUID projectId, String actorKind,
		List<String> actorIds) {
		Map<String, List<SessionRow>> rowsByActor = HashMap.newHashMap(actorIds.size());
		for (GenericRecord record : client.queryAll(NEWEST_OF_ACTORS, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "actorIds", actorIds))) {
			SessionRow row = toRow(record, projectId, actorKind);
			rowsByActor.computeIfAbsent(row.actorId(), (actorId) -> new ArrayList<>()).add(row);
		}
		return rowsByActor;
	}

	/**
	 * Splits actors into the batches {@link #newestVersionsOfActors} reads at once, keeping their order. A batch is
	 * bounded by its actor count and by the total length of its IDs.
	 *
	 * @param actorIds the actors
	 * @return the consecutive batches, empty when there are no actors
	 */
	public static List<List<String>> readBatches(List<String> actorIds) {
		List<List<String>> batches = new ArrayList<>();
		int batchStart = 0;
		int batchChars = 0;
		for (int i = 0; i < actorIds.size(); i++) {
			int length = actorIds.get(i).length();
			if (i > batchStart && (i - batchStart == ACTORS_PER_READ || batchChars + length > ACTOR_ID_CHARS_PER_READ)) {
				batches.add(actorIds.subList(batchStart, i));
				batchStart = i;
				batchChars = 0;
			}
			batchChars += length;
		}
		if (batchStart < actorIds.size()) {
			batches.add(actorIds.subList(batchStart, actorIds.size()));
		}
		return batches;
	}

	/**
	 * Lists the actors that have a session still open or pending at a pinned revision. Their sessions can close as the
	 * receipt watermark moves, so every publication re-replays them.
	 *
	 * @param projectId the project, from the authenticated session
	 * @param actorKind the actor kind
	 * @param pinnedRevision the published revision the caller pinned
	 * @return the actor IDs, ordered
	 */
	public List<String> openActorIds(UUID projectId, String actorKind, long pinnedRevision) {
		return client.queryAll(OPEN_ACTORS, Map.of("projectId", projectId.toString(), "actorKind", actorKind,
				"revision", pinnedRevision)).stream()
			.map((record) -> record.getString("actor_id")).toList();
	}

	private SessionRow toRow(GenericRecord record, UUID projectId, String actorKind) {
		return new SessionRow(projectId, actorKind, record.getString("actor_id"), record.getString("stream_id"),
			Scope.valueOf(record.getString("scope_name").toUpperCase(Locale.ROOT)), record.getString("partition_key"),
			record.getLong("publish_revision"), record.getLong("superseded_flag") == 1,
			record.getLong("started_ms"), record.getLong("ended_ms"), record.getLong("written_ms"),
			readRanges(record.getString("connected_json")), readRanges(record.getString("active_json")),
			record.getLong("active_ms"),
			CloseReason.valueOf(record.getString("close_reason").toUpperCase(Locale.ROOT)),
			record.getLong("left_censored_flag") == 1, record.getLong("estimated_flag") == 1,
			record.getLong("incomplete_flag") == 1, readAttributes(record.getString("context_json")),
			record.getInteger("retention_days"));
	}

	private List<Range> readRanges(String json) {
		try {
			List<Range> ranges = new ArrayList<>();
			for (long[] pair : objectMapper.readValue(json, long[][].class)) {
				ranges.add(new Range(pair[0], pair[1]));
			}
			return List.copyOf(ranges);
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored session ranges cannot be read", exception);
		}
	}

	private Map<String, String> readAttributes(String json) {
		try {
			return objectMapper.readValue(json, new TypeReference<Map<String, String>>() {
			});
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored session context cannot be read", exception);
		}
	}
}
