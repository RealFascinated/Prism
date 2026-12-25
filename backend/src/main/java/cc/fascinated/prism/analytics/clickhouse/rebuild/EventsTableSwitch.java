package cc.fascinated.prism.analytics.clickhouse.rebuild;

import com.clickhouse.client.api.Client;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;

/**
 * The ClickHouse side of swapping the rebuilt events table in under the name {@code events}: finding which shape a table
 * has, exchanging the tables and recreating the materialized views that read {@code events}. Every step can repeat, so a
 * swap that stopped halfway continues.
 * <p>
 * The views are created from the files in {@code db/events-rebuild}, because a view follows the table it was created on
 * and has to be created again on the table that now has the name. Every statement is preceded by a fence, which the
 * caller passes in to confirm it still holds the rebuild lock; a failing fence stops the swap before the statement.
 */
public final class EventsTableSwitch {

	static final String EVENTS = "events";
	static final String REBUILT = "events_v2";

	private static final String TARGET_SORTING_KEY = "project_id, event_name, timestamp";
	private static final List<String> VIEWS = List.of("events_hourly_mv", "actor_day_mv", "actor_first_touch_mv",
		"actor_receipts_mv", "events_received_minute_mv");

	/**
	 * Swaps in the rebuilt table at once when {@code events} holds no row, which is the case on a new install. A table
	 * that already has the new shape, or one that holds rows, is left alone.
	 *
	 * @param client the client to run statements on
	 * @param fence runs before each statement; throws when the caller no longer holds the rebuild lock
	 * @return {@code true} when the swap happened
	 */
	public static boolean switchIfEmpty(Client client, Runnable fence) {
		if (hasTargetShape(client, EVENTS) || !tableExists(client, REBUILT)
			|| client.queryAll("SELECT 1 FROM events LIMIT 1").size() > 0) {
			return false;
		}
		dropViews(client, fence);
		exchange(client, fence);
		execute(client, fence, "DROP TABLE IF EXISTS " + REBUILT + " SYNC");
		createViews(client, fence);
		return true;
	}

	/**
	 * Tells whether a table has the sort key of the rebuilt events table.
	 *
	 * @param client the client to run statements on
	 * @param table the table
	 * @return {@code true} when the table exists with that sort key
	 */
	public static boolean hasTargetShape(Client client, String table) {
		return client.queryAll("SELECT sorting_key FROM system.tables WHERE database = currentDatabase() "
			+ "AND name = {table:String}", Map.of("table", table)).stream()
			.anyMatch((row) -> TARGET_SORTING_KEY.equals(row.getString("sorting_key")));
	}

	static boolean tableExists(Client client, String table) {
		return !client.queryAll("SELECT 1 FROM system.tables WHERE database = currentDatabase() AND name = {table:String}",
			Map.of("table", table)).isEmpty();
	}

	static void dropViews(Client client, Runnable fence) {
		for (String view : VIEWS) {
			execute(client, fence, "DROP VIEW IF EXISTS " + view + " SYNC");
		}
	}

	/**
	 * Exchanges {@code events} and the rebuilt table in one atomic step, unless it already happened.
	 *
	 * @param client the client to run statements on
	 * @param fence runs before each statement; throws when the caller no longer holds the rebuild lock
	 */
	static void exchange(Client client, Runnable fence) {
		if (!hasTargetShape(client, EVENTS)) {
			preparePropertyCounts(client, fence);
			execute(client, fence, "EXCHANGE TABLES " + EVENTS + " AND " + REBUILT);
		}
	}

	/**
	 * Carries the property count migration across the exchange, including any rows copied before the migration ran.
	 *
	 * @param client the client to run statements on
	 * @param fence runs before each statement
	 */
	private static void preparePropertyCounts(Client client, Runnable fence) {
		String path = "db/migration/clickhouse/";
		String[] migrations = {"V90__events_property_count.sql", "V91__materialize_event_property_counts.sql"};
		for (String migration : migrations) {
			execute(client, fence,
				readSql(path + migration).replace("ALTER TABLE " + EVENTS + " ", "ALTER TABLE " + REBUILT + " "));
		}
	}

	static void createViews(Client client, Runnable fence) {
		for (String view : VIEWS) {
			execute(client, fence, readSql("db/events-rebuild/" + view + ".sql"));
		}
	}

	private static String readSql(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	static void execute(Client client, Runnable fence, String statement) {
		fence.run();
		client.execute(statement).join();
	}
}
