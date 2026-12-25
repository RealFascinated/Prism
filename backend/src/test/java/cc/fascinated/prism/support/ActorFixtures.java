package cc.fascinated.prism.support;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Writes and reads actor events and first-touch states straight in ClickHouse, so the actor tests can place each row at
 * an exact timestamp and receipt time without going through ingest.
 */
public final class ActorFixtures {

	/** Long enough that no TTL can expire a test row, whatever the wall clock says. */
	private static final int RETENTION_DAYS = 1825;

	/**
	 * Writes one stored event under the default test retention, see {@link #insertEvent(Client, UUID, String, String, String,
	 * long, long, String, int)}.
	 *
	 * @param client the ClickHouse client
	 * @param projectId the project the event belongs to
	 * @param actorKind the actor kind
	 * @param eventName the event name
	 * @param actorId the actor the event is for
	 * @param timestampMs when the event happened, in epoch milliseconds
	 * @param receivedMs when the event was received, in epoch milliseconds
	 * @param propertiesJson the event's properties as a JSON object, {@code {}} for none
	 */
	public static void insertEvent(Client client, UUID projectId, String actorKind, String eventName, String actorId,
		long timestampMs, long receivedMs, String propertiesJson) {
		insertEvent(client, projectId, actorKind, eventName, actorId, timestampMs, receivedMs, propertiesJson,
			RETENTION_DAYS);
	}

	/**
	 * Writes one stored event. The receipt time is explicit because the compiler only reads events received before its
	 * watermark, and the database default would be the wall clock.
	 *
	 * @param client the ClickHouse client
	 * @param projectId the project the event belongs to
	 * @param actorKind the actor kind
	 * @param eventName the event name
	 * @param actorId the actor the event is for
	 * @param timestampMs when the event happened, in epoch milliseconds
	 * @param receivedMs when the event was received, in epoch milliseconds
	 * @param propertiesJson the event's properties as a JSON object, {@code {}} for none
	 * @param retentionDays the retention the event is stored under
	 */
	public static void insertEvent(Client client, UUID projectId, String actorKind, String eventName, String actorId,
		long timestampMs, long receivedMs, String propertiesJson, int retentionDays) {
		insertRows(client, projectId, actorKind, eventName,
			List.of(new EventRow(actorId, timestampMs, receivedMs, propertiesJson)), retentionDays);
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
		insertRows(client, projectId, actorKind, eventName, rows, RETENTION_DAYS);
	}

	private static void insertRows(Client client, UUID projectId, String actorKind, String eventName,
		List<EventRow> rows, int retentionDays) {
		String values = rows.stream()
			.map(row -> "('" + projectId + "', '" + actorKind + "', '" + eventName + "', '" + row.actorId()
				+ "', fromUnixTimestamp64Milli(" + row.timestampMs() + "), fromUnixTimestamp64Milli(" + row.receivedMs()
				+ "), " + retentionDays + ", '" + row.propertiesJson() + "')")
			.collect(Collectors.joining(", "));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) " + SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES " + values).join();
	}

	/**
	 * Returns the aggregated row of one group, failing the test when the query returned no such group.
	 *
	 * @param rows the rows of one statement
	 * @param groupState the group state column value, such as {@code value} or {@code other}
	 * @param groupValue the group value column value
	 * @return the matching row
	 */
	public static GenericRecord groupRow(List<GenericRecord> rows, String groupState, String groupValue) {
		for (GenericRecord row : rows) {
			if (row.getString("group_state").equals(groupState) && row.getString("group_value").equals(groupValue)) {
				return row;
			}
		}
		throw new AssertionError("no " + groupState + " group " + groupValue);
	}

	/**
	 * Returns the epoch milliseconds of the instant the given number of days before now.
	 *
	 * @param days how many days back
	 * @return the epoch milliseconds
	 */
	public static long daysAgo(int days) {
		return Instant.now().minus(days, ChronoUnit.DAYS).toEpochMilli();
	}

	/**
	 * Counts the acquisition bindings installed for a project.
	 *
	 * @param client the ClickHouse client
	 * @param projectId the project
	 * @return the number of binding rows
	 */
	public static long bindingRows(Client client, UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_touch_bindings "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString())).getFirst()
			.getLong("row_count");
	}

	/**
	 * Reads the merged first touch of each dimension for one actor at revision 1, through the aggregate merge that readers
	 * use.
	 *
	 * @param client the ClickHouse client
	 * @param projectId the project the actor belongs to
	 * @param actorKind the actor kind
	 * @param actorId the actor
	 * @return the touch per dimension as {@code present:value}, empty when the actor has none
	 */
	public static Map<String, String> firstTouches(Client client, UUID projectId, String actorKind, String actorId) {
		List<GenericRecord> records = client.queryAll("SELECT dimension, "
			+ "concat(toString(tupleElement(argMinMerge(first_state), 1)), ':', tupleElement(argMinMerge(first_state), 2)) "
			+ "AS touch FROM actor_first_touch WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String} AND actor_id = {actorId:String} AND revision = 1 GROUP BY dimension",
			Map.of("projectId", projectId.toString(), "actorKind", actorKind, "actorId", actorId));
		Map<String, String> touches = new HashMap<>();
		for (GenericRecord record : records) {
			touches.put(record.getString("dimension"), record.getString("touch"));
		}
		return touches;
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
