package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsTableSwitch;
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
	private static ClickHouseTestDatabase shared;

	private final ClickHouseContainer server;
	private final String database;
	private final Client client;

	private ClickHouseTestDatabase(ClickHouseContainer server, String database, Client client) {
		this.server = server;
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
		return migrated(SharedClickHouse.plain());
	}

	/**
	 * Creates a new database on the given server, applies every bundled migration to it and swaps in the rebuilt events
	 * table, as a fresh install does at startup.
	 *
	 * @param server the running server to create the database on
	 * @return the migrated database; close it when the test is done
	 */
	public static ClickHouseTestDatabase migrated(ClickHouseContainer server) {
		ClickHouseTestDatabase created = migratedBeforeSwap(server);
		EventsTableSwitch.switchIfEmpty(created.client);
		return created;
	}

	/**
	 * Creates a new database on the given server and applies every bundled migration, leaving {@code events} in the
	 * shape of an installation that has not been rebuilt yet.
	 *
	 * @param server the running server to create the database on
	 * @return the migrated database; close it when the test is done
	 */
	public static ClickHouseTestDatabase migratedBeforeSwap(ClickHouseContainer server) {
		ClickHouseTestDatabase created = empty(server);
		new ClickHouseMigrator(created.client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
		return created;
	}

	/**
	 * Creates a new database with no tables on the given server.
	 *
	 * @param server the running server to create the database on
	 * @return the empty database; close it when the test is done
	 */
	public static ClickHouseTestDatabase empty(ClickHouseContainer server) {
		String database = "test_" + UUID.randomUUID().toString().replace("-", "");
		try (Client admin = clientFor(server, server.getDatabaseName())) {
			admin.execute("CREATE DATABASE " + database).join();
		}
		return new ClickHouseTestDatabase(server, database, clientFor(server, database));
	}

	private static Client clientFor(ClickHouseContainer server, String database) {
		return new Client.Builder()
			.addEndpoint(server.getHttpUrl())
			.setUsername(server.getUsername())
			.setPassword(server.getPassword())
			.setDefaultDatabase(database)
			.build();
	}

	/**
	 * The name of this database on its server.
	 */
	public String name() {
		return database;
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
		try (Client admin = clientFor(server, server.getDatabaseName())) {
			admin.execute("DROP DATABASE IF EXISTS " + database + " SYNC").join();
		}
		client.close();
	}
}
