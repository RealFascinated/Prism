package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.Client;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClickHouseProperties.class)
public class ClickHouseConfiguration {

	/** Bean name of the client for dashboard queries and registry scans; inject it with {@code @Qualifier}. */
	public static final String QUERY_CLIENT = "clickHouseQueryClient";

	/**
	 * Creates the client for ingest inserts and maintenance. It is the default {@link Client}; it is thread-safe and
	 * closed on shutdown.
	 *
	 * @param properties connection settings
	 * @return the ingest client
	 */
	@Bean(destroyMethod = "close")
	@Primary
	public Client clickHouseClient(ClickHouseProperties properties) {
		return build(properties, properties.ingestMaxConnections());
	}

	/**
	 * Creates the client for dashboard queries and registry scans, with its own smaller pool so heavy reads cannot
	 * starve ingest.
	 *
	 * @param properties connection settings
	 * @return the query client
	 */
	@Bean(name = QUERY_CLIENT, destroyMethod = "close")
	public Client clickHouseQueryClient(ClickHouseProperties properties) {
		return build(properties, properties.queryMaxConnections());
	}

	private static Client build(ClickHouseProperties properties, int maxConnections) {
		return new Client.Builder()
			.addEndpoint(properties.url())
			.setUsername(properties.user())
			.setPassword(properties.password())
			.setDefaultDatabase(properties.database())
			.setMaxConnections(maxConnections)
			.setConnectTimeout(properties.connectTimeout().toMillis(), ChronoUnit.MILLIS)
			.setSocketTimeout(properties.socketTimeout().toMillis(), ChronoUnit.MILLIS)
			.setConnectionRequestTimeout(properties.connectionRequestTimeout().toMillis(), ChronoUnit.MILLIS)
			.build();
	}

	/**
	 * Creates the migrator and applies pending migrations as soon as the bean is initialised, so a failure aborts
	 * startup before anything can use the schema.
	 *
	 * @param client the ingest client
	 * @return the migrator
	 */
	@Bean(initMethod = "migrate")
	public ClickHouseMigrator clickHouseMigrator(@Qualifier("clickHouseClient") Client client) {
		return new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN);
	}
}
