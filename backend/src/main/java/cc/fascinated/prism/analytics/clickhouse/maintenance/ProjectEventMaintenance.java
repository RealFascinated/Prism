package cc.fascinated.prism.analytics.clickhouse.maintenance;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Bulk changes to one project's stored events, always on {@code events} and the tables derived from it: the rollup
 * {@code events_hourly}, the per-actor {@code actor_day} and the versioned {@code actor_sessions}. Every statement is a
 * synchronous mutation ({@code mutations_sync = 2}), so it has finished when the call returns, and takes the project id
 * as a query parameter.
 */
@Component
public class ProjectEventMaintenance {

	private static final List<String> TABLES = List.of("events", "events_hourly", "actor_day", "actor_sessions",
		"actor_touch_bindings", "actor_first_touch", "actor_activity_names", "metric_series", "metric_samples",
		"metric_buckets", "metric_samples_5m", "metric_buckets_5m", "metric_samples_1h", "metric_buckets_1h",
		"metric_samples_1d", "metric_buckets_1d");
	private static final List<String> RETENTION_TABLES = List.of("events", "events_hourly", "actor_day",
		"actor_sessions", "actor_first_touch");

	private final Client client;
	private final ClickHouseMutations mutations;

	public ProjectEventMaintenance(Client client, ClickHouseMutations mutations) {
		this.client = client;
		this.mutations = mutations;
	}

	/**
	 * Deletes every event, rollup and session row of a project. Safe to repeat.
	 *
	 * @param projectId the project
	 */
	public void deleteEvents(UUID projectId) {
		for (String table : TABLES) {
			mutations.run("ALTER TABLE " + table + " DELETE WHERE project_id = {projectId:UUID}",
				Map.of("projectId", projectId.toString()));
		}
	}

	/**
	 * Counts the rows left for a project across every table, to verify a deletion.
	 *
	 * @param projectId the project
	 * @return the number of remaining rows
	 */
	public long countEvents(UUID projectId) {
		long total = 0;
		for (String table : TABLES) {
			List<GenericRecord> records = client.queryAll(
				"SELECT count() AS total FROM " + table + " WHERE project_id = {projectId:UUID}",
				Map.of("projectId", projectId.toString()));
			total += records.getFirst().getLong("total");
		}
		return total;
	}

	/**
	 * Deletes the events and rollup rows a retention change makes unretained, before the change is written. A row is
	 * expired when it is older than the lower of its stored retention and the new one, so a retention increase never
	 * brings back rows the old retention already dropped, and a decrease takes effect at once. Safe to repeat.
	 *
	 * @param projectId the project
	 * @param retentionDays the new retention in days
	 * @param nowMillis the time the retention is measured from, in epoch milliseconds
	 */
	public void removeExpired(UUID projectId, int retentionDays, long nowMillis) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "retentionDays", retentionDays,
			"nowMillis", nowMillis);
		mutations.run("ALTER TABLE events DELETE WHERE project_id = {projectId:UUID} "
			+ "AND timestamp < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
			+ "{retentionDays:UInt16}))", parameters);
		mutations.run("ALTER TABLE events_hourly DELETE WHERE project_id = {projectId:UUID} "
			+ "AND hour < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
			+ "{retentionDays:UInt16}))", parameters);
		mutations.run("ALTER TABLE actor_first_touch DELETE WHERE project_id = {projectId:UUID} "
			+ "AND first_at < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
			+ "{retentionDays:UInt16}))", parameters);
	}

	/**
	 * Tells whether any stored event of a project keeps longer than a retention, which is how a shrink is recognised: the
	 * events carry the retention they were written under, and a retention change rewrites them last.
	 *
	 * @param projectId the project
	 * @param retentionDays the retention to compare against, in days
	 * @return {@code true} when an event is stored under a longer retention
	 */
	public boolean hasRetentionAbove(UUID projectId, int retentionDays) {
		return !client.queryAll("SELECT 1 FROM events WHERE project_id = {projectId:UUID} "
			+ "AND retention_days > {retentionDays:UInt16} LIMIT 1",
			Map.of("projectId", projectId.toString(), "retentionDays", retentionDays)).isEmpty();
	}

	/**
	 * Rewrites the stored retention of a project's rows. Every table needs it: the rollup and {@code actor_day} merge
	 * {@code retention_days} with {@code max()}, so a lowered value would otherwise stay masked by the old one. The
	 * mutation recomputes the TTL of the rewritten parts, so no {@code MATERIALIZE TTL} is needed.
	 *
	 * @param projectId the project
	 * @param retentionDays the new retention in days
	 */
	public void updateRetention(UUID projectId, int retentionDays) {
		for (String table : RETENTION_TABLES) {
			mutations.run("ALTER TABLE " + table
				+ " UPDATE retention_days = {retentionDays:UInt16} WHERE project_id = {projectId:UUID}",
				Map.of("projectId", projectId.toString(), "retentionDays", retentionDays));
		}
	}
}
