package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.UUID;
import org.testcontainers.clickhouse.ClickHouseContainer;

/**
 * A fully migrated ClickHouse database for plain (non-Spring) tests. All tests in the JVM share one server.
 * {@link #shared()} migrates one database once for the whole JVM and {@link #clear()} empties its data tables between
 * tests; a test that changes the schema takes its own throwaway database from {@link #migrated()} instead.
 */
public final class ClickHouseTestDatabase implements AutoCloseable {

	private static final String MIGRATION_BOOKKEEPING_TABLE = "schema_migrations";
	private static final ClickHouseContainer SERVER = new ClickHouseContainer(TestImages.CLICKHOUSE);

	static {
		SERVER.start();
	}

	private static ClickHouseTestDatabase shared;

	private final String database;
	private final Client client;

	private ClickHouseTestDatabase(String database, Client client) {
		this.database = database;
		this.client = client;
	}

	/**
	 * The JVM-wide migrated database, created on first use. Tests run one at a time, so each test class clears it
	 * before it starts.
	 *
	 * @return the shared database; never close it
	 */
	public static synchronized ClickHouseTestDatabase shared() {
		if (shared == null) {
			shared = migrated();
		}
		return shared;
	}

	/**
	 * Creates a new database on the shared server and applies every bundled migration to it.
	 *
	 * @return the migrated database; close it when the test is done
	 */
	public static ClickHouseTestDatabase migrated() {
		String database = "test_" + UUID.randomUUID().toString().replace("-", "");
		try (Client admin = clientFor(SERVER.getDatabaseName())) {
			admin.execute("CREATE DATABASE " + database).join();
		}
		Client client = clientFor(database);
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
		return new ClickHouseTestDatabase(database, client);
	}

	private static Client clientFor(String database) {
		return new Client.Builder()
			.addEndpoint(SERVER.getHttpUrl())
			.setUsername(SERVER.getUsername())
			.setPassword(SERVER.getPassword())
			.setDefaultDatabase(database)
			.build();
	}

	/**
	 * The client bound to this database.
	 */
	public Client client() {
		return client;
	}

	/**
	 * Empties every data table, leaving the schema and the migration history in place. Materialized view targets are
	 * plain tables, so they are emptied too.
	 */
	public void clear() {
		for (GenericRecord table : client.queryAll("SELECT name FROM system.tables WHERE database = currentDatabase() "
			+ "AND engine NOT LIKE '%View' AND name != '" + MIGRATION_BOOKKEEPING_TABLE + "'")) {
			client.execute("TRUNCATE TABLE `" + table.getString(1) + "`").join();
		}
	}

	@Override
	public void close() {
		try (Client admin = clientFor(SERVER.getDatabaseName())) {
			admin.execute("DROP DATABASE IF EXISTS " + database + " SYNC").join();
		}
		client.close();
	}
}
