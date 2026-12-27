package cc.fascinated.prism.analytics.query.compiler.metric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.query.compiler.shared.CompiledQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QuerySource;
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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Counter points are one increase per publish window, stamped at the window end. A chart bucket narrower than the
 * spacing of the points must still read the true rate, not 0, and the buckets must add up to the points.
 */
class MetricSpreadTests {

	private static final Instant START = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS);

	private static ClickHouseTestDatabase database;
	private static Client client;
	private final UUID project = UUID.randomUUID();
	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(Duration.ofDays(400)),
		TestProperties.ingest(), Clock.systemUTC());

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		client = database.client();
	}

	@BeforeEach
	void clearData() {
		database.clear();
	}

	private void insertPoint(long endSeconds, long durationMillis, double value) {
		client.execute("INSERT INTO metric_samples (project_id, metric, fingerprint, timestamp, duration_ms, value, count, "
			+ "zero_count, min, max) VALUES ('" + project + "', 'requests', 1, fromUnixTimestamp64Milli("
			+ (START.toEpochMilli() + endSeconds * 1000) + "), " + durationMillis + ", " + value + ", 1, 0, " + value + ", "
			+ value + ")").join();
	}

	private Map<Long, Double> chart(String aggregation, String interval, long toSeconds) {
		QueryRequest request = new QueryRequest(null, "requests", aggregation, null, null, null, interval,
			START.toString(), START.plusSeconds(toSeconds).toString(), null, null, null, null, null, "metrics", "rate".equals(aggregation) ? "1s" : null, null,
			null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		CompiledQuery compiled = compiler.compile(project, QuerySource.METRICS, request, MetricKind.COUNTER, null);
		QuerySettings settings = new QuerySettings();
		compiled.serverSettings().forEach(settings::serverSetting);
		Map<Long, Double> byBucket = new LinkedHashMap<>();
		for (GenericRecord record : client.queryAll(compiled.sql(), compiled.parameters(), settings)) {
			long[] buckets = parseLongs(record.getString("buckets"));
			double[] values = parseDoubles(record.getString("metric"));
			for (int index = 0; index < buckets.length; index++) {
				byBucket.put(buckets[index], values[index]);
			}
		}
		return byBucket;
	}

	private static String[] cells(String array) {
		return array.substring(1, array.length() - 1).split(", ");
	}

	private static long[] parseLongs(String array) {
		return Arrays.stream(cells(array)).mapToLong(Long::parseLong).toArray();
	}

	private static double[] parseDoubles(String array) {
		return Arrays.stream(cells(array)).mapToDouble(Double::parseDouble).toArray();
	}

	@ParameterizedTest
	@ValueSource(strings = { "5s", "15s", "1m" })
	void aSixtySecondCounterHasNoEmptyBucketsAndTheBucketsAddUpToThePoints(String interval) {
		for (int minute = 1; minute <= 8; minute++) {
			insertPoint(minute * 60L, 60_000, 600);
		}
		long stepSeconds = "5s".equals(interval) ? 5 : "15s".equals(interval) ? 15 : 60;

		Map<Long, Double> sums = chart("sum", interval, 600);
		Map<Long, Double> rates = chart("rate", interval, 600);

		assertThat(sums).hasSize((int) (480 / stepSeconds));
		assertThat(sums.values()).allSatisfy((sum) -> assertThat(sum).isCloseTo(600.0 * stepSeconds / 60, within(1e-6)));
		assertThat(sums.values().stream().mapToDouble(Double::doubleValue).sum()).isCloseTo(4800, within(1e-6));
		assertThat(rates.values()).allSatisfy((rate) -> assertThat(rate).isCloseTo(10.0, within(1e-6)));
	}

	@Test
	void aPointEndingOnABucketBoundaryBelongsToTheBucketBeforeIt() {
		insertPoint(60, 15_000, 100);

		Map<Long, Double> sums = chart("sum", "15s", 120);

		assertThat(sums).containsOnlyKeys(START.getEpochSecond() + 45);
		assertThat(sums.values()).containsExactly(100.0);
	}

	@Test
	void aFifteenSecondCounterReadsTheSameAtFiveSecondBuckets() {
		for (int index = 1; index <= 20; index++) {
			insertPoint(index * 15L, 15_000, 30);
		}

		Map<Long, Double> sums = chart("sum", "5s", 300);
		Map<Long, Double> rates = chart("rate", "5s", 300);

		assertThat(sums).hasSize(60);
		assertThat(sums.values()).allSatisfy((sum) -> assertThat(sum).isCloseTo(10.0, within(1e-6)));
		assertThat(rates.values()).allSatisfy((rate) -> assertThat(rate).isCloseTo(2.0, within(1e-6)));
	}
}
