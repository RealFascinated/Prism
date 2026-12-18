package cc.fascinated.prism.analytics.clickhouse.config;

import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseDatabaseBootstrap;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildGate;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildProperties;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildRepository;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseStoragePolicyApplier;
import com.clickhouse.client.api.Client;
import java.time.temporal.ChronoUnit;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.annotation.Primary;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ClickHouseProperties.class, EventsRebuildProperties.class})
public class ClickHouseConfiguration {

	/** Bean name of the client for dashboard queries and registry scans; inject it with {@code @Qualifier}. */
	public static final String QUERY_CLIENT = "clickHouseQueryClient";

	/** Bean name of the default ingest client; inject it with {@code @Qualifier}. */
	public static final String INGEST_CLIENT = "clickHouseClient";

	/**
	 * Creates the client for ingest inserts and maintenance. It is the default {@link Client}; it is thread-safe and
	 * closed on shutdown.
	 *
	 * @param properties connection settings
	 */
	@Bean(name = INGEST_CLIENT, destroyMethod = "close")
	@Primary
	public Client clickHouseClient(ClickHouseProperties properties) {
		return build(properties, properties.ingestMaxConnections());
	}

	/**
	 * Creates the client for dashboard queries and registry scans, with its own smaller pool so heavy reads cannot
	 * starve ingest. Responses come back uncompressed: query results are small and capped, so compressing them costs
	 * ClickHouse and the backend more CPU (LZ4, block checksums and a decompression buffer per response) than the
	 * bytes it saves.
	 *
	 * @param properties connection settings
	 */
	@Bean(name = QUERY_CLIENT, destroyMethod = "close")
	public Client clickHouseQueryClient(ClickHouseProperties properties) {
		return builder(properties, properties.queryMaxConnections())
			.setDefaultDatabase(properties.database())
			.compressServerResponse(false)
			.build();
	}

	/**
	 * Builds a client that fails fast: no automatic retries (a refused call is answered at once and the caller decides
	 * whether to try again), and a short wait for a pooled connection. With one endpoint the client's endpoint
	 * quarantine has nothing to switch to and falls back to the same endpoint, so it has no effect on routing.
	 *
	 * @param properties     connection settings
	 * @param maxConnections pool size of the client
	 */
	public static Client build(ClickHouseProperties properties, int maxConnections) {
		return builder(properties, maxConnections).setDefaultDatabase(properties.database()).build();
	}

	/**
	 * Builds a single-connection client without a default database, for creating the database itself.
	 *
	 * @param properties connection settings
	 * @return the client; the caller closes it
	 */
	public static Client buildWithoutDatabase(ClickHouseProperties properties) {
		return builder(properties, 1).build();
	}

	/**
	 * Starts a client builder with the shared connection settings. Binary readers reuse their scratch buffers for
	 * fixed-width values, which is safe because every decoded value copies its bytes and a reader serves one response
	 * on one thread.
	 *
	 * @param properties     connection settings
	 * @param maxConnections pool size of the client
	 * @return the builder
	 */
	private static Client.Builder builder(ClickHouseProperties properties, int maxConnections) {
		return new Client.Builder()
			.allowBinaryReaderToReuseBuffers(true)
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
	 */
	@Bean(initMethod = "migrate")
	public ClickHouseMigrator clickHouseMigrator(@Qualifier(INGEST_CLIENT) Client client,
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
	 */
	@Bean(initMethod = "apply")
	@DependsOn("clickHouseMigrator")
	public ClickHouseStoragePolicyApplier clickHouseStoragePolicyApplier(
		@Qualifier(INGEST_CLIENT) Client client, ClickHouseProperties properties) {
		return new ClickHouseStoragePolicyApplier(client, properties.storagePolicy());
	}

	/**
	 * Creates the gate that holds ingest and event mutations off while the events table is rebuilt.
	 *
	 * @param repository the persisted rebuild state
	 */
	@Bean
	public EventsRebuildGate eventsRebuildGate(EventsRebuildRepository repository) {
		return new EventsRebuildGate(repository::phase, repository::isIngestPaused);
	}
}
