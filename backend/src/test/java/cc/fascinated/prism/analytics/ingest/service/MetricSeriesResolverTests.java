package cc.fascinated.prism.analytics.ingest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.validation.MetricFingerprints;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Runs the resolver against a fake {@code metric_series} table that answers the two lookups it issues, so the series
 * limits and the number of queries are checked without ClickHouse.
 */
class MetricSeriesResolverTests {

	private static final UUID PROJECT_ID = UUID.randomUUID();

	private final FakeSeriesTable table = new FakeSeriesTable();
	private final MetricSeriesResolver resolver = new MetricSeriesResolver(table.client(), properties());

	private static IngestProperties properties() {
		return new Binder(new MapConfigurationPropertySource(Map.of("prism.ingest.max-series-per-metric", "3",
			"prism.ingest.max-series-per-project", "5"))).bind("prism.ingest", IngestProperties.class).get();
	}

	private static ValidatedMetric counter(int index, String name, String id) {
		Instant end = Instant.parse("2026-03-04T10:00:00Z");
		return new ValidatedMetric(index, name, MetricKind.COUNTER, new TreeMap<>(Map.of("id", id)),
			end.minusSeconds(10), end, 1, null);
	}

	private ResolvedMetrics resolveAndStore(ValidatedMetric... points) {
		ResolvedMetrics resolved = resolver.resolve(PROJECT_ID, List.of(points), Set.of());
		table.store(resolved.series());
		return resolved;
	}

	@Test
	void pointsOverThePerMetricLimitFoldIntoTheOverflowSeries() {
		ResolvedMetrics first = resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"), counter(2, "m", "c"));
		ResolvedMetrics second = resolveAndStore(counter(0, "m", "d"), counter(1, "m", "e"), counter(2, "m", "a"));

		assertThat(first.overflowed()).isZero();
		assertThat(second.overflowed()).isEqualTo(2);
		assertThat(table.countOf("m")).isEqualTo(3);
		assertThat(table.overflowSeries("m")).isEqualTo(1);
	}

	@Test
	void pointsOverThePerProjectLimitFoldIntoTheOverflowSeries() {
		ResolvedMetrics response = resolveAndStore(counter(0, "x", "a"), counter(1, "x", "b"), counter(2, "x", "c"),
			counter(3, "y", "a"), counter(4, "y", "b"), counter(5, "y", "c"));

		assertThat(response.points()).hasSize(6);
		assertThat(response.overflowed()).isEqualTo(1);
		assertThat(table.countOf("x") + table.countOf("y")).isEqualTo(5);
	}

	@Test
	void theOverflowSeriesNeverCountsTowardTheLimit() {
		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"), counter(2, "m", "c"), counter(3, "m", "d"));
		ResolvedMetrics again = resolveAndStore(counter(0, "m", "e"), counter(1, "m", "a"));

		assertThat(again.overflowed()).isEqualTo(1);
		assertThat(table.countOf("m")).isEqualTo(3);
	}

	@Test
	void countsAreOnlyReadWhenTheBatchHasANewSeries() {
		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"));
		int queriesAfterCreate = table.queries();
		assertThat(table.countQueries()).isEqualTo(1);

		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"));
		resolveAndStore(counter(0, "m", "b"));

		assertThat(table.queries()).isEqualTo(queriesAfterCreate + 2);
		assertThat(table.countQueries()).isEqualTo(1);

		resolveAndStore(counter(0, "m", "c"));

		assertThat(table.countQueries()).isEqualTo(2);
	}

	@Test
	void churnedOutSeriesDoNotCountTowardTheLimits() {
		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"), counter(2, "m", "c"));
		table.expire("m", "a");
		table.expire("m", "b");

		ResolvedMetrics response = resolveAndStore(counter(0, "m", "d"), counter(1, "m", "e"));

		assertThat(response.overflowed()).isZero();
		assertThat(table.activeCountOf("m")).isEqualTo(3);
		assertThat(table.overflowSeries("m")).isZero();
	}

	@Test
	void aReappearingSeriesKeepsItsIdentityAndBecomesActiveAgain() {
		ResolvedMetrics first = resolveAndStore(counter(0, "m", "a"));
		table.expire("m", "a");
		resolveAndStore(counter(0, "m", "b"), counter(1, "m", "c"), counter(2, "m", "d"));

		ResolvedMetrics again = resolveAndStore(counter(0, "m", "a"));

		assertThat(again.overflowed()).isZero();
		assertThat(again.points().get(0).fingerprint()).isEqualTo(first.points().get(0).fingerprint());
		assertThat(table.countOf("m")).isEqualTo(4);
		assertThat(table.activeCountOf("m")).isEqualTo(4);
	}

	@Test
	void limitsStillApplyToActiveSeries() {
		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"), counter(2, "m", "c"));
		table.expire("m", "a");
		resolveAndStore(counter(0, "m", "d"));

		ResolvedMetrics response = resolveAndStore(counter(0, "m", "e"));

		assertThat(response.overflowed()).isEqualTo(1);
		assertThat(table.activeCountOf("m")).isEqualTo(3);
	}

	/** Answers the existing-series lookup and the count lookup from an in-memory set of series. */
	@Test
	void managedLabelPointsOverTheLimitAreRefusedInsteadOfFoldingIntoTheOverflowSeries() {
		resolveAndStore(counter(0, "m", "a"), counter(1, "m", "b"), counter(2, "m", "c"));

		ResolvedMetrics response = resolver.resolve(PROJECT_ID, List.of(counter(0, "m", "d"), counter(1, "m", "a")),
			Set.of("id"));

		assertThat(response.overflowed()).isZero();
		assertThat(response.rejected()).extracting(RejectedMetric::index, RejectedMetric::code)
			.containsExactly(tuple(0, "managed_series_limit"));
		assertThat(response.points()).extracting((point) -> point.metric().index()).containsExactly(1);
	}

	private static final class FakeSeriesTable {

		private static final Instant NOW = Instant.now();

		private final List<MetricSeries> stored = new ArrayList<>();
		private final Map<Long, Instant> lastSeen = new HashMap<>();
		private final Client client = mock(Client.class);
		private int queries;
		private int countQueries;

		FakeSeriesTable() {
			when(client.queryAll(anyString())).thenAnswer(invocation -> answer(invocation.getArgument(0)));
		}

		Client client() {
			return client;
		}

		int queries() {
			return queries;
		}

		int countQueries() {
			return countQueries;
		}

		void store(Collection<MetricSeries> series) {
			for (MetricSeries entry : series) {
				if (stored.stream().noneMatch((known) -> known.fingerprint() == entry.fingerprint())) {
					stored.add(entry);
				}
				lastSeen.put(entry.fingerprint(), NOW);
			}
		}

		void expire(String metric, String id) {
			long fingerprint = MetricFingerprints.of(metric, new TreeMap<>(Map.of("id", id)));
			lastSeen.put(fingerprint, NOW.minus(Duration.ofDays(MetricSeriesResolver.ACTIVE_WINDOW_DAYS + 1)));
		}

		long activeCountOf(String metric) {
			return stored.stream()
				.filter((series) -> series.metric().equals(metric) && !isOverflow(series) && isActive(series)).count();
		}

		private boolean isActive(MetricSeries series) {
			return lastSeen.get(series.fingerprint())
				.isAfter(NOW.minus(Duration.ofDays(MetricSeriesResolver.ACTIVE_WINDOW_DAYS)));
		}

		long countOf(String metric) {
			return stored.stream().filter((series) -> series.metric().equals(metric) && !isOverflow(series)).count();
		}

		long overflowSeries(String metric) {
			return stored.stream().filter((series) -> series.metric().equals(metric) && isOverflow(series)).count();
		}

		private static boolean isOverflow(MetricSeries series) {
			return series.labels().containsKey(MetricSeriesResolver.OVERFLOW_LABEL);
		}

		private List<GenericRecord> answer(String sql) {
			queries++;
			List<GenericRecord> rows = new ArrayList<>();
			if (!sql.contains("uniqExact")) {
				for (MetricSeries series : stored) {
					if (sql.contains("('" + series.metric() + "', " + Long.toUnsignedString(series.fingerprint()) + ")")) {
						GenericRecord row = mock(GenericRecord.class);
						when(row.getString("fingerprint")).thenReturn(Long.toUnsignedString(series.fingerprint()));
						when(row.getString("kind")).thenReturn(series.kind().wireName());
						rows.add(row);
					}
				}
				return rows;
			}
			countQueries++;
			boolean activeOnly = sql.contains("last_seen >= now64(3) - toIntervalDay("
				+ MetricSeriesResolver.ACTIVE_WINDOW_DAYS + ")");
			List<MetricSeries> counted = stored.stream()
				.filter((series) -> !isOverflow(series) && (!activeOnly || isActive(series))).toList();
			List<String> metrics = stored.stream().map(MetricSeries::metric).distinct().toList();
			for (String metric : metrics) {
				if (sql.contains("metric IN (") && sql.contains("'" + metric + "'")) {
					rows.add(countRow("metric_count", metric,
							counted.stream().filter((series) -> series.metric().equals(metric)).count()));
				}
			}
			rows.add(countRow("project_count", "", counted.size()));
			return rows;
		}

		private static GenericRecord countRow(String part, String metric, long seriesCount) {
			GenericRecord row = mock(GenericRecord.class);
			when(row.getString("part")).thenReturn(part);
			when(row.getString("metric")).thenReturn(metric);
			when(row.getLong("series_count")).thenReturn(seriesCount);
			return row;
		}
	}
}
