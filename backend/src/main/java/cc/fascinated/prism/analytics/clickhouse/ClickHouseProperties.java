package cc.fascinated.prism.analytics.clickhouse;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Connection settings for the single ClickHouse user the application uses, bound from {@code prism.clickhouse}. Ingest
 * and dashboard reads use separate clients with their own pool, so slow reads can never hold the connections that
 * inserts need.
 *
 * @param url                      HTTP endpoint of the ClickHouse server
 * @param user                     ClickHouse user name
 * @param password                 ClickHouse password
 * @param database                 database every query runs against by default
 * @param ingestMaxConnections     pool size of the client that writes events and does maintenance; every insert holds
 *                                 a connection until ClickHouse has flushed it (up to
 *                                 {@code asyncInsertBusyTimeout}), so size it for the peak requests per second times
 *                                 that, with headroom
 * @param queryMaxConnections      pool size of the client that runs dashboard queries and registry scans; it is also
 *                                 the most such queries running at once, so keep it near the cores ClickHouse can
 *                                 give to queries
 * @param connectTimeout           time allowed to open a connection
 * @param socketTimeout            longest silence on an open connection before the call fails; keep it above the
 *                                 query {@code max_execution_time}
 * @param connectionRequestTimeout how long a call waits for a free pooled connection before it is refused with
 *                                 {@code 503 server_busy}; the clients never retry on their own
 * @param asyncInsertBusyTimeout   longest ClickHouse holds async inserts to merge them into one part; every insert
 *                                 request waits that long at most, so lower values mean more, smaller parts
 * @param storagePolicy            name of a storage policy defined in the ClickHouse server config; when set, the raw
 *                                 events table is switched to it on startup (see docs/clickhouse-storage.md); empty
 *                                 keeps the built-in local policy
 */
@ConfigurationProperties("prism.clickhouse")
public record ClickHouseProperties(String url, String user, String password, String database,
	@DefaultValue("1024") int ingestMaxConnections,
	@DefaultValue("16") int queryMaxConnections,
	@DefaultValue("5s") Duration connectTimeout,
	@DefaultValue("30s") Duration socketTimeout,
	@DefaultValue("1s") Duration connectionRequestTimeout,
	@DefaultValue("1s") Duration asyncInsertBusyTimeout,
	@DefaultValue("") String storagePolicy) {
}
