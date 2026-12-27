package cc.fascinated.prism.platform.monitoring.collector;

import static cc.fascinated.prism.platform.monitoring.collector.StatsPoints.collect;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards;
import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.query.compiler.metric.MetricQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.platform.monitoring.MonitoringProperties;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps the built-in Prism metrics dashboard in step with what Prism publishes: every metric it reads must be one the
 * meter specs or the stats collectors write, and every aggregation must be one the kind of that metric supports.
 */
class PrismMetricsDashboardTests extends IntegrationTestBase {

	@Autowired
	private QueryRunner queryRunner;
	@Autowired
	private Client clickHouse;
	@Autowired
	private PostgresStatsCollector postgresStats;
	@Autowired
	private MonitoringProperties properties;
	@Autowired
	private ClickHouseProperties clickHouseProperties;
	@Autowired
	private JsonMapper mapper;

	private enum Kind {
		COUNTER,
		GAUGE,
		HISTOGRAM
	}

	private Map<String, Kind> publishedMetrics() throws Exception {
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'dashboard_test', now64(3), 30, "
			+ "CAST('{\"first\":1}' AS JSON) FROM numbers(3)").get();
		Map<String, Kind> kinds = new HashMap<>();
		for (MeterSpec spec : MeterSpecs.ALL) {
			kinds.put(spec.metricName(), switch (spec.kind()) {
				case GAUGE -> Kind.GAUGE;
				case COUNTER -> Kind.COUNTER;
				case TIMER -> Kind.HISTOGRAM;
			});
		}
		Instant now = Instant.now();
		collect(postgresStats, now).forEach((point) -> kinds.putIfAbsent(point.name(), Kind.GAUGE));
		collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), now)
			.forEach((point) -> kinds.putIfAbsent(point.name(), Kind.GAUGE));
		Set<String> counterFigures = new HashSet<>();
		counterFigures.add(MetricPoints.READ_FAILURES);
		counterFigures.addAll(ClickHouseStatsCollector.SERVER_COUNTER_EVENTS.values());
		counterFigures.addAll(ClickHouseStatsCollector.CPU_MS_EVENTS.values());
		counterFigures.addAll(ClickHouseStatsCollector.SERVER_CPU_EVENTS.values());
		counterFigures.addAll(ClickHouseStatsCollector.TIERED_COUNTER_EVENTS.values());
		counterFigures.forEach((name) -> kinds.put(name, Kind.COUNTER));
		Set<String> gaugeFigures = new HashSet<>(TieredStorageStatsTests.TIERED_EVENTS);
		gaugeFigures.addAll(ClickHouseStatsCollector.SERVER_METRIC_EVENTS.values());
		gaugeFigures.addAll(ClickHouseStatsCollector.TIERED_METRIC_EVENTS.values());
		gaugeFigures.forEach((name) -> kinds.putIfAbsent(name, Kind.GAUGE));
		return kinds;
	}

	private record Reading(String panel, String metric, String aggregation) {
	}

	private static List<Reading> readings(JsonNode dashboard) {
		List<Reading> readings = new ArrayList<>();
		for (JsonNode panel : dashboard.path("panels")) {
			JsonNode query = panel.path("query");
			if (!"metrics".equals(query.path("source").asString())) {
				continue;
			}
			String id = panel.path("id").asString();
			String metric = query.path("metric").asString();
			if ("heatmap".equals(panel.path("type").asString())) {
				readings.add(new Reading(id, metric, "heatmap"));
			}
			if (query.has("aggregation")) {
				readings.add(new Reading(id, metric, query.path("aggregation").asString()));
			}
			for (JsonNode entry : query.path("metrics")) {
				readings.add(new Reading(id, metric, entry.path("aggregation").asString()));
			}
		}
		return readings;
	}

	@Test
	void everyMetricTheDashboardReadsIsPublishedWithAKindThatSupportsTheAggregation() throws Exception {
		Map<String, Kind> published = publishedMetrics();
		JsonNode tiered = new BuiltinDashboards(mapper,
			TestProperties.clickHouse("http://localhost:8123", "default", "", "prism", "prism_tiered")).prismMetrics();

		List<Reading> readings = readings(tiered);

		assertThat(readings).isNotEmpty();
		for (Reading reading : readings) {
			Kind kind = published.get(reading.metric());
			assertThat(kind).as("panel %s reads unknown metric %s", reading.panel(), reading.metric()).isNotNull();
			Set<String> allowed = MetricQueryCompiler.KIND_AGGREGATIONS.get(MetricKind.valueOf(kind.name())).stream()
				.map(Aggregation::wireName).collect(Collectors.toSet());
			if ("heatmap".equals(reading.aggregation())) {
				assertThat(kind).as("heatmap %s reads %s", reading.panel(), reading.metric()).isEqualTo(Kind.HISTOGRAM);
			} else {
				assertThat(allowed).as("panel %s reads %s as %s", reading.panel(), reading.metric(), kind)
					.contains(reading.aggregation());
			}
		}
	}
}
