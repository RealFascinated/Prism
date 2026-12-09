package cc.fascinated.prism.analytics.registry.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the event and property registry, bound from {@code prism.registry}.
 *
 * @param refreshInterval  pause between the end of one refresh run and the start of the next
 * @param initialLookback  how far back the first refresh of a project looks for events
 * @param overlap          how far before the newest recorded event a refresh starts reading, so events that became
 *                         visible late are not missed (re-reading is harmless)
 * @param scanPageSize     rows one ClickHouse scan query returns; a project with more event names or property keys is
 *                         read in several pages, nothing is skipped
 * @param maxExecutionTime ClickHouse {@code max_execution_time} for each scan query
 * @param maxMemoryUsage   ClickHouse {@code max_memory_usage} in bytes for each scan query
 * @param maxRowsToRead    ClickHouse {@code max_rows_to_read} for each scan query; a project that needs more fails its
 *                         refresh (logged) and is retried on the next run
 * @param defaultLimit     rows a list endpoint returns when the caller gives no limit
 * @param maxLimit         most rows a caller may ask a list endpoint for
 * @param maxPrefixLength  longest accepted event name prefix in characters
 */
@ConfigurationProperties("prism.registry")
public record RegistryProperties(
	@DefaultValue("5m") Duration refreshInterval,
	@DefaultValue("30d") Duration initialLookback,
	@DefaultValue("1m") Duration overlap,
	@DefaultValue("10000") int scanPageSize,
	@DefaultValue("30s") Duration maxExecutionTime,
	@DefaultValue("2147483648") long maxMemoryUsage,
	@DefaultValue("1000000000") long maxRowsToRead,
	@DefaultValue("100") int defaultLimit,
	@DefaultValue("1000") int maxLimit,
	@DefaultValue("128") int maxPrefixLength) {
}
