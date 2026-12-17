package cc.fascinated.prism.analytics.clickhouse.migration;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.common.validation.Identifier;
import com.clickhouse.client.api.Client;
import java.util.Map;

/**
 * Creates the configured ClickHouse database when it does not exist yet, so a fresh server needs no manual setup. The
 * connecting user needs the {@code CREATE DATABASE} privilege.
 */
public final class ClickHouseDatabaseBootstrap {

	/**
	 * Runs {@code CREATE DATABASE IF NOT EXISTS} for {@link ClickHouseProperties#database()} over a short-lived client
	 * that has no default database, because the default one would point at the database that is missing. An existing
	 * database is left untouched.
	 *
	 * @param properties connection settings
	 * @throws IllegalStateException if the database name is not made of letters, digits and underscores, or ClickHouse
	 *                               refuses the statement
	 */
	public static void ensureExists(ClickHouseProperties properties) {
		String database = properties.database();
		ClickHouseSql.requireSafeIdentifier(database, "prism.clickhouse.database");
		try (Client client = ClickHouseConfiguration.buildWithoutDatabase(properties)) {
			client.execute("CREATE DATABASE IF NOT EXISTS {database:Identifier}", Map.of("database", database)).join();
		} catch (Exception exception) {
			throw new IllegalStateException("Cannot create the ClickHouse database '" + database + "': "
				+ exception.getMessage(), exception);
		}
	}
}
