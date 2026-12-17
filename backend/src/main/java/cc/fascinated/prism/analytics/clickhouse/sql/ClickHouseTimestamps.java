package cc.fascinated.prism.analytics.clickhouse.sql;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Formats instants as the UTC text ClickHouse accepts for {@code DateTime64(3)} columns in JSONEachRow inserts.
 */
public final class ClickHouseTimestamps {

	/**
	 * Millisecond-precision UTC timestamp format, shared by every writer so they all emit the same text.
	 */
	public static final DateTimeFormatter FORMATTER =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);
}
