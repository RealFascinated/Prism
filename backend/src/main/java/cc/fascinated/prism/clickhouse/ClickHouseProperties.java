package cc.fascinated.prism.clickhouse;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Connection settings for the single ClickHouse user the application uses, bound from {@code prism.clickhouse}.
 *
 * @param url      HTTP endpoint of the ClickHouse server
 * @param user     ClickHouse user name
 * @param password ClickHouse password
 * @param database database every query runs against by default
 */
@ConfigurationProperties("prism.clickhouse")
public record ClickHouseProperties(String url, String user, String password, String database) {
}
