package cc.fascinated.prism.analytics.ingest.commit;

import com.clickhouse.data.ClickHouseFormat;
import java.util.List;

/**
 * The ClickHouse tables an ingest batch is written to, in the order they are committed: the series first, so no
 * sample is ever stored without its series row. Each table has a fixed encoding, so the rows of many requests
 * concatenate into one insert.
 */
public enum CommitTable {

	EVENTS("events", ClickHouseFormat.RowBinary, List.of("project_id", "event_name", "timestamp", "received_at",
		"value", "actor_id", "actor_kind", "retention_days", "properties")),
	METRIC_SERIES("metric_series", ClickHouseFormat.JSONEachRow, List.of()),
	METRIC_SAMPLES("metric_samples", ClickHouseFormat.JSONEachRow, List.of()),
	METRIC_BUCKETS("metric_buckets", ClickHouseFormat.JSONEachRow, List.of());

	private final String tableName;
	private final ClickHouseFormat format;
	private final List<String> columns;

	CommitTable(String tableName, ClickHouseFormat format, List<String> columns) {
		this.tableName = tableName;
		this.format = format;
		this.columns = columns;
	}

	public String tableName() {
		return tableName;
	}

	public ClickHouseFormat format() {
		return format;
	}

	public List<String> columns() {
		return columns;
	}

	/**
	 * Whether the rows of this table may only be stored once the request's earlier tables are, because they refer to the
	 * series.
	 *
	 * @return {@code true} for the samples and the buckets
	 */
	public boolean followsSeries() {
		return this == METRIC_SAMPLES || this == METRIC_BUCKETS;
	}

	/**
	 * The bit this table has in the ledger's record of what a batch has stored.
	 *
	 * @return {@code 1 << ordinal}
	 */
	public int bit() {
		return 1 << ordinal();
	}
}
