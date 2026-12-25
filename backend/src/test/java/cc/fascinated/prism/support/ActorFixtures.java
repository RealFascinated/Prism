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
		insertEvents(client, projectId, actorKind, eventName,
			List.of(new EventRow(actorId, timestampMs, receivedMs, propertiesJson)));
	}

	/**
	 * Writes many stored events of one project, actor kind and event name in a single statement, so a test that needs
	 * hundreds of rows does not pay a round trip for each.
	 *
	 * @param client    the ClickHouse client
	 * @param projectId the project the events belong to
	 * @param actorKind the actor kind
	 * @param eventName the event name
	 * @param rows      the events to write
	 */
	public static void insertEvents(Client client, UUID projectId, String actorKind, String eventName,
		List<EventRow> rows) {
		String values = rows.stream()
			.map(row -> "('" + projectId + "', '" + actorKind + "', '" + eventName + "', '" + row.actorId()
				+ "', fromUnixTimestamp64Milli(" + row.timestampMs() + "), fromUnixTimestamp64Milli(" + row.receivedMs()
				+ "), " + RETENTION_DAYS + ", '" + row.propertiesJson() + "')")
			.collect(Collectors.joining(", "));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES " + values).join();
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
		seedFirstTouches(client, projectId, actorKind, dimension,
			List.of(new FirstTouchRow(actorId, present, value, atMs)));
	}

	/**
	 * Writes the revision 1 first-touch states of many actors of one project, actor kind and dimension in a single
	 * statement.
	 *
	 * @param client    the ClickHouse client
	 * @param projectId the project the actors belong to
	 * @param actorKind the actor kind
	 * @param dimension the acquisition dimension the states are for
	 * @param rows      the actors' first touches
	 */
	public static void seedFirstTouches(Client client, UUID projectId, String actorKind, String dimension,
		List<FirstTouchRow> rows) {
		String selects = rows.stream()
			.map(row -> {
				String digest = "'digest-" + row.actorId() + "-" + row.atMs() + "'";
				return "SELECT toUUID('" + projectId + "'), '" + actorKind + "', '" + row.actorId() + "', '" + dimension
					+ "', 1, argMinState(tuple(toUInt8(" + (row.present() ? 1 : 0) + "), '" + row.value()
					+ "'), tuple(fromUnixTimestamp64Milli(" + row.atMs() + "), fromUnixTimestamp64Milli(" + row.atMs() + "), "
					+ digest + ")), fromUnixTimestamp64Milli(" + row.atMs() + "), " + RETENTION_DAYS;
			})
			.collect(Collectors.joining(" UNION ALL "));
		client.execute("INSERT INTO actor_first_touch (project_id, actor_kind, actor_id, dimension, revision, "
			+ "first_state, first_at, retention_days) " + selects).join();
	}

	public record EventRow(String actorId, long timestampMs, long receivedMs, String propertiesJson) {
	}

	public record FirstTouchRow(String actorId, boolean present, String value, long atMs) {
	}
}
