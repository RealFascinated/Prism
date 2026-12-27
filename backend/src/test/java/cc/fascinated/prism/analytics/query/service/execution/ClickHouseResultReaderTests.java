package cc.fascinated.prism.analytics.query.service.execution;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Reads results through the query runner against a real ClickHouse. Every value must read exactly as the client's own
 * records read it, and rows must keep their values while the reader reuses its buffers.
 */
class ClickHouseResultReaderTests extends IntegrationTestBase {

	private static final List<String> TYPED_COLUMNS = List.of("count", "signed", "ratio", "name", "day", "at", "id",
		"missing", "label", "price", "flag", "ip", "list");
	private static final String TYPED = "SELECT toUInt64(42) AS count, toInt32(-7) AS signed, 1.5 AS ratio, "
		+ "'text' AS name, toDate('2026-03-04') AS day, toDateTime64('2026-03-04 05:06:07.089', 3, 'UTC') AS at, "
		+ "toUUID('00000000-0000-0000-0000-000000000001') AS id, CAST(NULL AS Nullable(Int64)) AS missing, "
		+ "CAST('a' AS LowCardinality(String)) AS label, toDecimal64(2.25, 2) AS price, true AS flag, "
		+ "toIPv4('10.0.0.1') AS ip, [1, 2] AS list";

	@Autowired
	private QueryRunner queryRunner;
	@Autowired
	private Client clickHouse;

	@Test
	void everyColumnReadsAsTheClientRecordReadsIt() {
		ClickHouseRow row = queryRunner.run(TYPED, Map.of(), Map.of()).getFirst();
		GenericRecord expected = clickHouse.queryAll(TYPED).getFirst();

		for (String column : TYPED_COLUMNS) {
			assertThat(outcome(() -> row.getString(column))).as("%s as text", column)
				.isEqualTo(outcome(() -> expected.getString(column)));
			assertThat(outcome(() -> row.getLong(column))).as("%s as long", column)
				.isEqualTo(outcome(() -> expected.getLong(column)));
			assertThat(outcome(() -> row.getDouble(column))).as("%s as double", column)
				.isEqualTo(outcome(() -> expected.getDouble(column)));
			assertThat(row.hasValue(column)).as("%s has a value", column).isEqualTo(expected.hasValue(column));
		}
		assertThat(row.getList("list")).isEqualTo(expected.getList("list"));
	}

	@Test
	void aResultWithNoRowsStillNamesItsColumns() {
		QueryResult<ClickHouseRow> rows = queryRunner.run(
			"SELECT number AS position, toString(number) AS text FROM numbers(10) WHERE number > 100", Map.of(), Map.of());

		assertThat(rows).isEmpty();
		assertThat(rows.column("text")).isEqualTo(1);
		assertThat(rows.findColumn("absent")).isEqualTo(-1);
	}

	@Test
	void everyRowOfALargeResultKeepsItsOwnValues() {
		int rowCount = 200_000;
		QueryResult<ClickHouseRow> rows = queryRunner.run("SELECT number AS position, toString(number) AS text, "
			+ "toUInt256(number) AS wide FROM numbers(" + rowCount + ")", Map.of(), Map.of());
		int positionColumn = rows.column("position");
		int textColumn = rows.column("text");
		int wideColumn = rows.column("wide");

		assertThat(rows).hasSize(rowCount);
		for (int i = 0; i < rowCount; i++) {
			ClickHouseRow row = rows.get(i);
			assertThat(row.getLong(positionColumn)).isEqualTo(i);
			assertThat(row.getString(textColumn)).isEqualTo(Integer.toString(i));
			assertThat(row.getLong(wideColumn)).isEqualTo(i);
		}
	}

	/**
	 * Runs a read and keeps either its value or the type and message of its failure, so a read and the client's
	 * reference read can be compared whether they succeed or fail.
	 *
	 * @param read the read to run
	 * @return the value, or the failure's class and message
	 */
	private static Object outcome(Supplier<Object> read) {
		try {
			return read.get();
		} catch (RuntimeException exception) {
			return exception.getClass().getName() + ": " + exception.getMessage();
		}
	}
}
