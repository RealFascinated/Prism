package cc.fascinated.prism.analytics.clickhouse.maintenance;

import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildGate;
import cc.fascinated.prism.analytics.ingest.service.KnownSeriesCache;
import com.clickhouse.client.api.Client;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Bulk changes to one project's stored rows: deleting all of them when the project is deleted, and the retention
 * rewrites of {@code events} and the tables derived from it. Every statement waits until it has finished on every
 * replica, and takes the project id as a query parameter.
 */
@Component
public class ProjectEventMaintenance {

	/** Every table holding rows of a project; each one's sort key starts with {@code project_id}. */
	private static final List<String> PROJECT_TABLES = List.of("events", "events_hourly", "events_received_minute",
		"actor_day", "actor_day_backfill_progress", "actor_receipts", "actor_sessions", "actor_touch_bindings",
		"actor_first_touch", "actor_activity_names", "metric_series", "metric_samples", "metric_buckets",
		"metric_samples_5m", "metric_buckets_5m", "metric_samples_1h", "metric_buckets_1h", "metric_samples_1d",
		"metric_buckets_1d");
	private static final List<String> RETENTION_TABLES = List.of("events", "events_hourly", "events_received_minute",
		"actor_day", "actor_sessions", "actor_first_touch");
	private static final String TABLES_WITH_ROWS = PROJECT_TABLES.stream()
		.map((table) -> "(SELECT '" + table + "' AS table_name FROM " + table
			+ " WHERE project_id = {projectId:UUID} LIMIT 1)")
		.collect(Collectors.joining(" UNION ALL "));

	private final Client client;
	private final ClickHouseMutations mutations;
	private final EventsRebuildGate rebuildGate;
	private final KnownSeriesCache knownSeries;

	public ProjectEventMaintenance(Client client, ClickHouseMutations mutations, EventsRebuildGate rebuildGate,
		KnownSeriesCache knownSeries) {
		this.client = client;
		this.mutations = mutations;
		this.rebuildGate = rebuildGate;
		this.knownSeries = knownSeries;
	}

	/**
	 * Deletes every row a project holds. Only the tables that still hold rows get a delete, so a project that never
	 * stored anything, or a retry after a partial run, changes no part at all. Each delete is lightweight: it writes a
	 * row mask for the parts holding the project instead of rewriting every column of those parts, which on the
	 * time-partitioned tables would mean every part the project has rows in; the masked rows leave the disk when their
	 * parts next merge. Ingest forgets the project's remembered metric series. Safe to repeat.
	 *
	 * @param projectId the project
	 */
	public void deleteProjectRows(UUID projectId) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString());
		rebuildGate.runMutation(() -> {
			for (String table : tablesWithRows(projectId)) {
				mutations.delete("DELETE FROM " + table + " WHERE project_id = {projectId:UUID}", parameters);
			}
		});
		knownSeries.forgetProject(projectId);
	}

	/**
	 * Lists the tables that still hold rows of a project, to verify a deletion. One query that reads at most a granule
	 * per part and table, because every sort key starts with the project id.
	 *
	 * @param projectId the project
	 * @return the table names, empty when nothing is left
	 */
	public List<String> tablesWithRows(UUID projectId) {
		return client.queryAll(TABLES_WITH_ROWS, Map.of("projectId", projectId.toString())).stream()
			.map((row) -> row.getString("table_name"))
			.toList();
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
		rebuildGate.runMutation(() -> mutations.run("ALTER TABLE events DELETE WHERE project_id = {projectId:UUID} "
			+ "AND timestamp < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
			+ "{retentionDays:UInt16}))", parameters));
		mutations.run("ALTER TABLE events_hourly DELETE WHERE project_id = {projectId:UUID} "
			+ "AND hour < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
			+ "{retentionDays:UInt16}))", parameters);
		mutations.run("ALTER TABLE events_received_minute DELETE WHERE project_id = {projectId:UUID} "
			+ "AND received_minute < fromUnixTimestamp64Milli({nowMillis:Int64}) - toIntervalDay(least(retention_days, "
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
		rebuildGate.runMutation(() -> {
			for (String table : RETENTION_TABLES) {
				mutations.run("ALTER TABLE " + table
					+ " UPDATE retention_days = {retentionDays:UInt16} WHERE project_id = {projectId:UUID}",
					Map.of("projectId", projectId.toString(), "retentionDays", retentionDays));
			}
		});
	}
}
