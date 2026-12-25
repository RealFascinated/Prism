package cc.fascinated.prism.support;

import com.clickhouse.client.api.Client;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Writes actor events and first-touch states straight into ClickHouse, so the query compiler's tests can place each row at
 * an exact timestamp and receipt time without going through ingest.
 */
public final class ActorFixtures {

	/** Long enough that no TTL can expire a test row, whatever the wall clock says. */
	private static final int RETENTION_DAYS = 1825;

	/**
	 * Writes one stored event. The receipt time is explicit because the compiler only reads events received before its
	 * watermark, and the database default would be the wall clock.
	 *
	 * @param client         the ClickHouse client
	 * @param projectId      the project the event belongs to
	 * @param actorKind      the actor kind
	 * @param eventName      the event name
	 * @param actorId        the actor the event is for
	 * @param timestampMs   when the event happened, in epoch milliseconds
	 * @param receivedMs    when the event was received, in epoch milliseconds
	 * @param propertiesJson the event's properties as a JSON object, {@code {}} for none
	 */
	public static void insertEvent(Client client, UUID projectId, String actorKind, String eventName, String actorId,
		long timestampMs, long receivedMs, String propertiesJson) {
		insertEvents(client, List.of(new EventRow(projectId, actorKind, eventName, actorId, timestampMs, receivedMs,
			propertiesJson)));
	}

	/**
	 * Writes many stored events in one statement, for tests that seed many rows: each statement costs a round trip, so
	 * one row at a time is slow. Does nothing for an empty list.
	 *
	 * @param client the ClickHouse client
	 * @param rows   the events, each written as {@link #insertEvent} would write it
	 */
	public static void insertEvents(Client client, List<EventRow> rows) {
		if (rows.isEmpty()) {
			return;
		}
		String values = rows.stream().map(ActorFixtures::eventValues).collect(Collectors.joining(", "));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) " + SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES " + values).join();
	}

	private static String eventValues(EventRow row) {
		return "('" + row.projectId() + "', '" + row.actorKind() + "', '" + row.eventName() + "', '" + row.actorId()
			+ "', fromUnixTimestamp64Milli(" + row.timestampMs() + "), fromUnixTimestamp64Milli(" + row.receivedMs() + "), "
			+ RETENTION_DAYS + ", '" + row.propertiesJson() + "')";
	}

	/**
	 * One stored event for {@link #insertEvents}. Times are epoch milliseconds.
	 */
	public record EventRow(UUID projectId, String actorKind, String eventName, String actorId, long timestampMs,
		long receivedMs, String propertiesJson) {
	}

	/**
	 * Writes the first-touch state of one actor at revision 1, as {@code actor_first_touch} stores it.
	 *
	 * @param client     the ClickHouse client
	 * @param projectId  the project the actor belongs to
	 * @param actorKind  the actor kind
	 * @param dimension  the acquisition dimension the state is for
	 * @param actorId    the actor
	 * @param present    whether the first touch carried the dimension; {@code false} records a measured absence
	 * @param value      the dimension's value, or empty when absent
	 * @param atMs       when the first touch happened, in epoch milliseconds
	 */
	public static void seedFirstTouch(Client client, UUID projectId, String actorKind, String dimension, String actorId,
		boolean present, String value, long atMs) {
		String digest = "'digest-" + actorId + "-" + atMs + "'";
		client.execute("INSERT INTO actor_first_touch (project_id, actor_kind, actor_id, dimension, revision, "
			+ "first_state, first_at, retention_days) SELECT toUUID('" + projectId + "'), '" + actorKind + "', '" + actorId
			+ "', '" + dimension + "', 1, argMinState(tuple(toUInt8(" + (present ? 1 : 0) + "), '" + value
			+ "'), tuple(fromUnixTimestamp64Milli(" + atMs + "), fromUnixTimestamp64Milli(" + atMs + "), " + digest
			+ ")), fromUnixTimestamp64Milli(" + atMs + "), " + RETENTION_DAYS).join();
	}
}
