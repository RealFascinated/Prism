package cc.fascinated.prism.analytics.clickhouse.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildGate;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildPhase;
import cc.fascinated.prism.analytics.ingest.service.KnownSeriesCache;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests the project purge against the fully migrated schema. The project tables are read from the schema, not from the
 * purge, so a new table holding project rows that the purge misses fails here.
 */
class ProjectEventMaintenanceTests {

	private static final Pattern DATE = Pattern.compile("(SimpleAggregateFunction\\(\\w+, )?Date.*");
	private static final Pattern NUMBER = Pattern.compile(
		"(SimpleAggregateFunction\\(\\w+, )?(Nullable\\()?(U?Int|Float)\\d+\\)*");

	private static ClickHouseTestDatabase database;
	private static Client client;

	private ProjectEventMaintenance maintenance;

	@BeforeAll
	static void connect() {
		database = ClickHouseTestDatabase.shared();
		client = database.client();
	}

	@BeforeEach
	void clearData() {
		database.clear();
		maintenance = new ProjectEventMaintenance(client, new ClickHouseMutations(client),
			new EventsRebuildGate(() -> EventsRebuildPhase.DONE, () -> false), new KnownSeriesCache());
	}

	@Test
	void regressionDeletingAProjectRemovesItsRowsFromEveryProjectTableAndNoOtherRows() {
		UUID doomed = UUID.randomUUID();
		UUID survivor = UUID.randomUUID();
		List<String> tables = projectTables();
		for (String table : tables) {
			insertRow(table, doomed);
			insertRow(table, survivor);
		}
		assertThat(maintenance.tablesWithRows(doomed)).containsExactlyInAnyOrderElementsOf(tables);

		maintenance.deleteProjectRows(doomed);

		assertThat(tables).allSatisfy((table) -> {
			assertThat(count(table, doomed)).as(table).isZero();
			assertThat(count(table, survivor)).as(table).isPositive();
		});
		assertThat(maintenance.tablesWithRows(doomed)).isEmpty();
	}

	@Test
	void regressionDeletingAProjectMutatesOnlyTheTablesHoldingItsRows() {
		UUID projectId = UUID.randomUUID();
		insertRow("actor_touch_bindings", projectId);

		maintenance.deleteProjectRows(projectId);
		maintenance.deleteProjectRows(projectId);

		assertThat(client.queryAll("SELECT table FROM system.mutations WHERE database = currentDatabase() "
			+ "AND position(command, {projectId:String}) > 0", Map.of("projectId", projectId.toString())).stream()
			.map((row) -> row.getString("table")).toList()).containsExactly("actor_touch_bindings");
	}

	/**
	 * Lists every stored table of the schema that has a {@code project_id} column.
	 */
	private static List<String> projectTables() {
		return client.queryAll("SELECT name FROM system.tables WHERE database = currentDatabase() "
			+ "AND engine LIKE '%MergeTree' AND name IN (SELECT table FROM system.columns "
			+ "WHERE database = currentDatabase() AND name = 'project_id')").stream()
			.map((row) -> row.getString("name")).toList();
	}

	/**
	 * Inserts one row of a project into any project table: the project id, a retention of 30 days, the current time in
	 * every date column, so no TTL expires it, 1 in every number column, so no summing merge drops it as all zero, and
	 * the column defaults everywhere else.
	 *
	 * @param table the table
	 * @param projectId the project the row belongs to
	 */
	private static void insertRow(String table, UUID projectId) {
		List<String> columns = new ArrayList<>();
		List<String> values = new ArrayList<>();
		for (GenericRecord column : client.queryAll("SELECT name, type FROM system.columns "
			+ "WHERE database = currentDatabase() AND table = {table:String} AND default_kind NOT IN ('MATERIALIZED', "
			+ "'ALIAS')", Map.of("table", table))) {
			String name = column.getString("name");
			if (name.equals("project_id")) {
				columns.add(name);
				values.add("{projectId:UUID}");
			} else if (name.equals("retention_days")) {
				columns.add(name);
				values.add("30");
			} else if (DATE.matcher(column.getString("type")).matches()) {
				columns.add(name);
				values.add("now64(3)");
			} else if (NUMBER.matcher(column.getString("type")).matches()) {
				columns.add(name);
				values.add("1");
			}
		}
		client.execute("INSERT INTO " + table + " (" + String.join(", ", columns) + ") SELECT "
			+ String.join(", ", values), Map.of("projectId", projectId.toString())).join();
	}

	private static long count(String table, UUID projectId) {
		return client.queryAll("SELECT count() AS total FROM " + table + " WHERE project_id = {projectId:UUID}",
			Map.of("projectId", projectId.toString())).getFirst().getLong("total");
	}
}
