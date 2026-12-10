package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.Client;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ClickHouseProperties.class, MetricRetentionProperties.class})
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

	/**
	 * Builds a client that fails fast: no automatic retries (a refused call is answered at once and the caller decides
	 * whether to try again), and a short wait for a pooled connection. With one endpoint the client's endpoint
	 * quarantine has nothing to switch to and falls back to the same endpoint, so it has no effect on routing.
	 *
	 * @param properties     connection settings
	 * @param maxConnections pool size of the client
	 * @return the client
	 */
	static Client build(ClickHouseProperties properties, int maxConnections) {
		return builder(properties, maxConnections).setDefaultDatabase(properties.database()).build();
	}

	/**
	 * Builds a single-connection client without a default database, for creating the database itself.
	 *
	 * @param properties connection settings
	 * @return the client; the caller closes it
	 */
	static Client buildWithoutDatabase(ClickHouseProperties properties) {
		return builder(properties, 1).build();
	}

	private static Client.Builder builder(ClickHouseProperties properties, int maxConnections) {
		return new Client.Builder()
			.addEndpoint(properties.url())
			.setUsername(properties.user())
			.setPassword(properties.password())
			.setMaxConnections(maxConnections)
			.setMaxRetries(0)
			.setConnectTimeout(properties.connectTimeout().toMillis(), ChronoUnit.MILLIS)
			.setSocketTimeout(properties.socketTimeout().toMillis(), ChronoUnit.MILLIS)
			.setConnectionRequestTimeout(properties.connectionRequestTimeout().toMillis(), ChronoUnit.MILLIS);
	}

	/**
	 * Creates the database if missing, then the migrator, and applies pending migrations as soon as the bean is
	 * initialised, so a failure aborts startup before anything can use the schema.
	 *
	 * @param client     the ingest client
	 * @param properties connection settings
	 * @return the migrator
	 */
	@Bean(initMethod = "migrate")
	public ClickHouseMigrator clickHouseMigrator(@Qualifier("clickHouseClient") Client client,
		ClickHouseProperties properties) {
		ClickHouseDatabaseBootstrap.ensureExists(properties);
		return new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN);
	}

	/**
	 * Applies the configured storage policy to the events table once the migrations have run, so a missing or refused
	 * policy aborts startup. Does nothing when {@code prism.clickhouse.storage-policy} is empty.
	 *
	 * @param client     the ingest client
	 * @param properties connection settings
	 * @return the applier
	 */
	@Bean(initMethod = "apply")
	@DependsOn("clickHouseMigrator")
	public ClickHouseStoragePolicyApplier clickHouseStoragePolicyApplier(
		@Qualifier("clickHouseClient") Client client, ClickHouseProperties properties) {
		return new ClickHouseStoragePolicyApplier(client, properties.storagePolicy());
	}

	/**
	 * Applies the configured raw metric retention once the migrations have run.
	 *
	 * @param client     the ingest client
	 * @param properties the metric retention setting
	 * @return the applier
	 */
	@Bean(initMethod = "apply")
	@DependsOn("clickHouseMigrator")
	public MetricRetentionApplier metricRetentionApplier(@Qualifier("clickHouseClient") Client client,
		MetricRetentionProperties properties) {
		return new MetricRetentionApplier(client, properties.rawRetentionDays());
	}
}
