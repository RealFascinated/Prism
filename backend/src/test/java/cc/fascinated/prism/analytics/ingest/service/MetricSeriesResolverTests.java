package cc.fascinated.prism.analytics.ingest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.validation.MetricFingerprints;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.metrics.service.MetricKindRegistry;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * Runs the resolver against the real {@code metric_series} table, because the limits depend on how the counting query
 * treats unsigned fingerprints, the active window and the overflow series.
 */
class MetricSeriesResolverTests extends IntegrationTestBase {

	private final UUID projectId = UUID.randomUUID();
	private final Map<String, MetricKind> registeredKinds = new HashMap<>();

	@Autowired
	private Client clickHouse;

	private MetricSeriesResolver resolver() {
		MetricKindRegistry registry = mock(MetricKindRegistry.class);
		when(registry.establish(any(), any())).thenAnswer((invocation) -> {
			Map<String, MetricKind> proposed = invocation.getArgument(1);
			Map<String, MetricKind> established = new HashMap<>();
			proposed.forEach((metric, kind) -> established.put(metric, registeredKinds.computeIfAbsent(metric, (name) -> kind)));
			return established;
		});
		IngestProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(
			"prism.ingest.max-series-per-metric", "3", "prism.ingest.max-series-per-project", "5")))
			.bind("prism.ingest", IngestProperties.class).get();
		return new MetricSeriesResolver(clickHouse, properties, registry);
	}

	private static ValidatedMetric counter(int index, String name, String id) {
		Instant end = Instant.parse("2026-03-04T10:00:00Z");
		return new ValidatedMetric(index, name, MetricKind.COUNTER, new TreeMap<>(Map.of("id", id)),
			end.minusSeconds(10), end, 1, null);
	}

	private void seed(String id, Duration age) throws Exception {
		long fingerprint = MetricFingerprints.of("m", new TreeMap<>(Map.of("id", id)));
		registeredKinds.put("m", MetricKind.COUNTER);
		clickHouse.execute("INSERT INTO metric_series (project_id, metric, fingerprint, kind, labels, first_seen, last_seen) "
			+ "VALUES ('" + projectId + "', 'm', " + Long.toUnsignedString(fingerprint) + ", 'counter', map('id', '" + id
			+ "'), now64(3) - toIntervalSecond(" + age.toSeconds() + "), now64(3) - toIntervalSecond(" + age.toSeconds()
			+ "))").get();
	}

	private static Duration expired() {
		return Duration.ofDays(MetricSeriesResolver.ACTIVE_WINDOW_DAYS + 1);
	}

	@Test
	void aReappearingSeriesKeepsItsIdentityAndIsNotCheckedAgainstTheLimit() throws Exception {
		seed("a", expired());
		seed("b", Duration.ZERO);
		seed("c", Duration.ZERO);
		seed("d", Duration.ZERO);

		ResolvedMetrics again = resolver().resolve(projectId, List.of(counter(0, "m", "a")), Set.of());

		assertThat(again.overflowed()).isZero();
		assertThat(again.points().get(0).fingerprint())
			.isEqualTo(MetricFingerprints.of("m", new TreeMap<>(Map.of("id", "a"))));
	}

	@Test
	void limitsStillApplyToActiveSeries() throws Exception {
		seed("a", expired());
		seed("b", Duration.ZERO);
		seed("c", Duration.ZERO);
		seed("d", Duration.ZERO);

		ResolvedMetrics response = resolver().resolve(projectId, List.of(counter(0, "m", "e")), Set.of());

		assertThat(response.overflowed()).isEqualTo(1);
	}

	@Test
	void managedLabelPointsOverTheLimitAreRefusedInsteadOfFoldingIntoTheOverflowSeries() throws Exception {
		seed("a", Duration.ZERO);
		seed("b", Duration.ZERO);
		seed("c", Duration.ZERO);

		ResolvedMetrics response = resolver().resolve(projectId, List.of(counter(0, "m", "d"), counter(1, "m", "a")),
			Set.of("id"));

		assertThat(response.overflowed()).isZero();
		assertThat(response.rejected()).extracting(RejectedMetric::index, RejectedMetric::code)
			.containsExactly(tuple(0, "managed_series_limit"));
		assertThat(response.points()).extracting((point) -> point.metric().index()).containsExactly(1);
	}

	@Test
	void regressionASeriesOfAnotherKindIsRejectedWhenTheMetricIsRegisteredAsOneKind() throws Exception {
		seed("a", Duration.ZERO);

		ResolvedMetrics response = resolver().resolve(projectId, List.of(
			new ValidatedMetric(0, "m", MetricKind.GAUGE, new TreeMap<>(Map.of("id", "b")),
				Instant.parse("2026-03-04T09:59:50Z"), Instant.parse("2026-03-04T10:00:00Z"), 1, null),
			counter(1, "m", "c")), Set.of());

		assertThat(response.rejected()).extracting(RejectedMetric::index, RejectedMetric::code)
			.containsExactly(tuple(0, "kind_conflict"));
		assertThat(response.points()).extracting((point) -> point.metric().index()).containsExactly(1);
	}
}
