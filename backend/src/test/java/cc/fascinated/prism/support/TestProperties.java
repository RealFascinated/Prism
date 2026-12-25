package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.platform.monitoring.MonitoringProperties;
import java.time.Duration;
import org.springframework.util.unit.DataSize;
import java.util.Map;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Production-equivalent property groups for tests that build components by hand. Every test takes its values from here
 * so a default change is made once.
 */
public final class TestProperties {

	/**
	 * Query limits matching the production defaults.
	 */
	public static QueryProperties query() {
		return query(Duration.ofDays(400));
	}

	/**
	 * Query limits matching the production defaults, with a different longest time range.
	 *
	 * @param maxTimeRange longest time range a query may cover
	 */
	public static QueryProperties query(Duration maxTimeRange) {
		return query(maxTimeRange, 20);
	}

	/**
	 * Query limits matching the production defaults, with a different longest time range or slow-query cap.
	 *
	 * @param maxTimeRange       longest time range a query may cover
	 * @param slowMaxPerInterval most slow queries recorded per metrics publish interval
	 */
	public static QueryProperties query(Duration maxTimeRange, int slowMaxPerInterval) {
		return new Binder(new MapConfigurationPropertySource(Map.of("prism.query.max-time-range",
			maxTimeRange.toMillis() + "ms", "prism.query.slow-max-per-interval", slowMaxPerInterval)))
			.bindOrCreate("prism.query", QueryProperties.class);
	}

	/**
	 * Query limits matching the production defaults, with some properties overridden.
	 *
	 * @param overrides values keyed by full property name, such as {@code prism.query.max-buckets}
	 */
	public static QueryProperties query(Map<String, Object> overrides) {
		return new Binder(new MapConfigurationPropertySource(overrides)).bindOrCreate("prism.query", QueryProperties.class);
	}

	/**
	 * Ingest limits matching the production defaults.
	 */
	public static IngestProperties ingest() {
		return new Binder(new MapConfigurationPropertySource(Map.of())).bindOrCreate("prism.ingest", IngestProperties.class);
	}

	/**
	 * Monitoring intervals matching the production defaults.
	 */
	public static MonitoringProperties monitoring() {
		return monitoring(true);
	}

	/**
	 * Monitoring intervals matching the production defaults, with the internal project enabled or disabled.
	 *
	 * @param enabled whether the internal project and its publisher exist
	 */
	public static MonitoringProperties monitoring(boolean enabled) {
		return new Binder(new MapConfigurationPropertySource(Map.of("prism.metrics.internal.enabled", enabled)))
			.bindOrCreate("prism.metrics", MonitoringProperties.class);
	}

	/**
	 * ClickHouse connection settings for a container, with the production pool timeouts.
	 *
	 * @param url the HTTP endpoint of the container
	 * @param user the database user
	 * @param password the database password
	 * @param database the database name
	 * @param storagePolicy the storage policy, or an empty string for the default
	 */
	public static ClickHouseProperties clickHouse(String url, String user, String password, String database,
		String storagePolicy) {
		return clickHouse(url, user, password, database, 256, 16, Duration.ofSeconds(1), storagePolicy);
	}

	/**
	 * ClickHouse connection settings for a container, with a custom pool and connection wait.
	 *
	 * @param url the HTTP endpoint of the container
	 * @param user the database user
	 * @param password the database password
	 * @param database the database name
	 * @param ingestMaxConnections pool size of the ingest client
	 * @param queryMaxConnections pool size of the query client
	 * @param connectionRequestTimeout how long a call waits for a free pooled connection
	 * @param storagePolicy the storage policy, or an empty string for the default
	 */
	public static ClickHouseProperties clickHouse(String url, String user, String password, String database,
		int ingestMaxConnections, int queryMaxConnections, Duration connectionRequestTimeout, String storagePolicy) {
		return new ClickHouseProperties(url, user, password, database, ingestMaxConnections, queryMaxConnections,
			Duration.ofSeconds(5), Duration.ofSeconds(30), connectionRequestTimeout, Duration.ofSeconds(1), Duration.ofSeconds(15), DataSize.ofMegabytes(10),
			storagePolicy);
	}
}
