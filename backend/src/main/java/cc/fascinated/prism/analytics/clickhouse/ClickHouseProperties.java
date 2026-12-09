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
 * @param ingestMaxConnections     pool size of the client that writes events and does maintenance
 * @param queryMaxConnections      pool size of the client that runs dashboard queries and registry scans; it is also
 *                                 the most such queries running at once
 * @param connectTimeout           time allowed to open a connection
 * @param socketTimeout            longest silence on an open connection before the call fails; keep it above the
 *                                 query {@code max_execution_time}
 * @param connectionRequestTimeout how long a call waits for a free pooled connection; a query that waits longer fails
 */
@ConfigurationProperties("prism.clickhouse")
public record ClickHouseProperties(String url, String user, String password, String database,
	@DefaultValue("20") int ingestMaxConnections,
	@DefaultValue("8") int queryMaxConnections,
	@DefaultValue("5s") Duration connectTimeout,
	@DefaultValue("30s") Duration socketTimeout,
	@DefaultValue("5s") Duration connectionRequestTimeout) {
}
