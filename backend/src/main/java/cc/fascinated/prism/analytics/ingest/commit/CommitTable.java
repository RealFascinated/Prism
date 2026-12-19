package cc.fascinated.prism.analytics.ingest.commit;

import com.clickhouse.data.ClickHouseFormat;
import java.util.List;

/**
 * The ClickHouse tables an ingest batch is group committed to. Each table has a fixed encoding, so the rows of many
 * requests concatenate into one insert. The metric tables are not here: metric points are acknowledged once ClickHouse
 * has buffered them and are written by {@code MetricWriter}. A new constant must be appended, because its ordinal is the
 * bit the ledger stores.
 */
public enum CommitTable {

	EVENTS("events", ClickHouseFormat.RowBinary, List.of("project_id", "event_name", "timestamp", "received_at",
		"value", "actor_id", "actor_kind", "retention_days", "properties"));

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
	 * The bit this table has in the ledger's record of what a batch has stored.
	 *
	 * @return {@code 1 << ordinal}
	 */
	public int bit() {
		return 1 << ordinal();
	}
}
