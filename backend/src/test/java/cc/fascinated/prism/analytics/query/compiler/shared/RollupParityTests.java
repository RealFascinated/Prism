package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every reduction the hourly rollup answers returns exactly the rows the raw events return, for windows that start and
 * end inside an hour, sit inside one hour, cover whole hours and hold nothing. Each case runs the same request twice,
 * once as compiled and once with a filter that only the raw events can answer.
 */
class RollupParityTests {

	private static final int RETENTION_DAYS = 30;
	private static final Instant FIRST_HOUR = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(8, ChronoUnit.HOURS);
	private static final QueryFilter FORCE_RAW = new QueryFilter("region", "neq", "nowhere");
	private static final List<List<String>> METRIC_SETS = List.of(List.of("count", "rate", "sum", "avg", "min", "max", "unique"),
		List.of("count", "first_seen", "last_seen"));

	private static ClickHouseTestDatabase database;
	private static Client client;
	private static final UUID PROJECT = UUID.randomUUID();
	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(Duration.ofDays(400)),
		TestProperties.ingest(), Clock.systemUTC());

	/**
	 * Writes the shared fixture once: every case only reads it, so the rows are not rewritten per case.
	 */
	@BeforeAll
	static void insertEvents() {
		database = ClickHouseTestDatabase.shared();
		client = database.client();
		database.clear();
		insert("a", minutes(10), "1");
		insert("a", minutes(50), "3");
		insert("a", minutes(60), "5");
		insert("a", minutes(150), "2");
		insert("a", minutes(239) + 59_999 - 59_000, "4");
		insert("a", minutes(245), "NULL");
		insert("b", minutes(20), "10");
		insert("b", minutes(135), "20");
		insert("b", minutes(190), "NULL");
		insert("c", minutes(90), "7");
	}

	private static long minutes(int count) {
		return FIRST_HOUR.toEpochMilli() + count * 60_000L;
	}

	private static void insert(String eventName, long timestampMillis, String value) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, value, retention_days) "
			+ "VALUES ('" + PROJECT + "', 'web', '" + eventName + "', 'actor', fromUnixTimestamp64Milli(" + timestampMillis
			+ "), " + value + ", " + RETENTION_DAYS + ")").join();
	}

	static Stream<Arguments> windows() {
		return Stream.of(Arguments.of("partial hours at both edges", 30, 200),
			Arguments.of("whole hours", 60, 180),
			Arguments.of("inside one hour", 10, 40),
			Arguments.of("hour boundary to the next hour", 60, 120),
			Arguments.of("no events", 272, 310),
			Arguments.of("every event", 0, 300));
	}

	private String iso(int minutes) {
		return Instant.ofEpochMilli(minutes(minutes)).toString();
	}

	private QueryRequest table(String eventName, List<String> groupBy, List<QueryFilter> given, int from, int to,
		List<String> aggregations) {
		List<QueryFilter> filters = new ArrayList<>(given);
		if (eventName == null) {
			filters.add(new QueryFilter("event_name", "in", List.of("a", "b", "c")));
		}
		List<QueryMetric> metrics = new ArrayList<>();
		for (String aggregation : aggregations) {
			metrics.add(new QueryMetric(aggregation, aggregation, "unique".equals(aggregation) ? "event_name" : null,
				"rate".equals(aggregation) ? "1h" : null));
		}
		return new QueryRequest(eventName, null, null, null, groupBy, filters, null, iso(from), iso(to), null, metrics, null,
			null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private QueryRequest series(String eventName, List<String> groupBy, List<QueryFilter> given, int from, int to,
		List<String> aggregations) {
		QueryRequest request = table(eventName, groupBy, given, from, to, aggregations);
		return new QueryRequest(eventName, null, null, null, groupBy, request.filters(), "1h", request.from(), request.to(), null,
			request.metrics(), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
			null, null, null, null, null);
	}

	private List<List<String>> run(QueryRequest request, boolean expectRollup) {
		CompiledQuery compiled = QueryCompilers.compile(compiler, PROJECT, request, RETENTION_DAYS);
		assertThat(compiled.fromRollup()).isEqualTo(expectRollup);
		QuerySettings settings = new QuerySettings();
		compiled.serverSettings().forEach(settings::serverSetting);
		List<List<String>> rows = new ArrayList<>();
		for (GenericRecord record : client.queryAll(compiled.sql(), compiled.parameters(), settings)) {
			List<String> cells = new ArrayList<>();
			for (int column = 1; column <= record.getSchema().getColumns().size(); column++) {
				cells.add(record.getString(column));
			}
			rows.add(cells);
		}
		List<List<String>> aligned = new ArrayList<>();
		for (List<String> row : rows) {
			aligned.add(alignedByBucket(row));
		}
		aligned.sort((left, right) -> left.toString().compareTo(right.toString()));
		return aligned;
	}

	private static List<String> alignedByBucket(List<String> row) {
		int bucketColumn = -1;
		for (int column = 0; column < row.size(); column++) {
			if (row.get(column) != null && row.get(column).startsWith("[")) {
				bucketColumn = column;
				break;
			}
		}
		if (bucketColumn < 0) {
			return row;
		}
		List<List<String>> arrays = new ArrayList<>();
		for (String cell : row) {
			arrays.add(cell != null && cell.startsWith("[") ? List.of(cell.substring(1, cell.length() - 1).split(", ")) : null);
		}
		List<Integer> order = new ArrayList<>();
		for (int index = 0; index < arrays.get(bucketColumn).size(); index++) {
			order.add(index);
		}
		List<String> buckets = arrays.get(bucketColumn);
		order.sort((left, right) -> Long.compare(Long.parseLong(buckets.get(left)), Long.parseLong(buckets.get(right))));
		List<String> result = new ArrayList<>();
		for (int column = 0; column < row.size(); column++) {
			List<String> array = arrays.get(column);
			result.add(array == null ? row.get(column) : order.stream().map(array::get).toList().toString());
		}
		return result;
	}

	private List<QueryFilter> rawOnly(List<QueryFilter> filters) {
		List<QueryFilter> all = new ArrayList<>(filters);
		all.add(FORCE_RAW);
		return all;
	}

	@ParameterizedTest(name = "table over {0}")
	@MethodSource("windows")
	void tableMatchesRawEvents(String name, int from, int to) {
		for (String eventName : new String[] { null, "a", "b" }) {
			for (List<String> groupBy : List.of(List.<String>of(), List.of("event_name"))) {
				if (eventName != null && !groupBy.isEmpty()) {
					continue;
				}
				for (List<String> aggregations : METRIC_SETS) {
					List<List<String>> fromRollup = run(table(eventName, groupBy, List.of(), from, to, aggregations),
						Math.ceilDiv(from, 60) < Math.floorDiv(to, 60));
					List<List<String>> fromRaw = run(table(eventName, groupBy, rawOnly(List.of()), from, to, aggregations),
						false);
					assertThat(fromRollup).as("event %s grouped by %s over %s", eventName, groupBy, aggregations)
						.isEqualTo(fromRaw);
				}
			}
		}
	}

	@ParameterizedTest(name = "series over {0}")
	@MethodSource("windows")
	void multiSeriesMatchesRawEvents(String name, int from, int to) {
		for (String eventName : new String[] { null, "a" }) {
			boolean grouped = eventName == null;
			List<String> groupBy = grouped ? List.of("event_name") : List.of();
			for (List<String> aggregations : METRIC_SETS) {
				List<List<String>> fromRollup = run(series(eventName, groupBy, List.of(), from, to, aggregations), true);
				List<List<String>> fromRaw = run(series(eventName, groupBy, rawOnly(List.of()), from, to, aggregations),
					false);
				assertThat(fromRollup).as("event %s over %s", eventName, aggregations).isEqualTo(fromRaw);
			}
		}
	}
}
