package cc.fascinated.prism.analytics.clickhouse;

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

	private static final List<String> TABLES = List.of("events", "events_hourly", "actor_day", "actor_sessions");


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
	 * Rewrites the stored retention of a project's rows. Every table needs it: the rollup and {@code actor_day} merge
	 * {@code retention_days} with {@code max()}, so a lowered value would otherwise stay masked by the old one. The
	 * mutation recomputes the TTL of the rewritten parts, so no {@code MATERIALIZE TTL} is needed.
	 *
	 * @param projectId the project
	 * @param retentionDays the new retention in days
	 */
	public void updateRetention(UUID projectId, int retentionDays) {
		for (String table : TABLES) {
			mutations.run("ALTER TABLE " + table
				+ " UPDATE retention_days = {retentionDays:UInt16} WHERE project_id = {projectId:UUID}",
				Map.of("projectId", projectId.toString(), "retentionDays", retentionDays));
		}
	}
}
