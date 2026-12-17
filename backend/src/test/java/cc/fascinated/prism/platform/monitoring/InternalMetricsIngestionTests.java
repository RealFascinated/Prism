package cc.fascinated.prism.platform.monitoring;

import static cc.fascinated.prism.support.TestJson.values;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.service.IngestMetrics;
import cc.fascinated.prism.analytics.ingest.service.IngestService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.TestProperties;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * Publishes real timers, counters and gauges into the internal project of a real ClickHouse and reads them back
 * through the query endpoint.
 */
@TestPropertySource(properties = {"prism.metrics.publish-interval=1h", "prism.ingest.max-series-per-metric=3"})
class InternalMetricsIngestionTests extends IntegrationTestBase {

	private static final Duration PERIOD = Duration.ofSeconds(30);

	@Autowired
	private InternalProjectProvisioner provisioner;
	@Autowired
	private IngestService ingestService;
	@Autowired
	private ProjectRepository projectRepository;
	@Autowired
	private SlowQueryRecorder slowQueryRecorder;
	@Autowired
	private IngestProperties ingestProperties;
	@Autowired
	private MeterRegistry applicationRegistry;
	@Autowired
	private Client clickHouse;
	@Autowired
	private IngestMetrics ingestMetrics;
	@Autowired
	private ClickHouseMetrics clickHouseMetrics;

	private final String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
	private final CompositeMeterRegistry registry = new CompositeMeterRegistry();
	private final HistogramMeterRegistry histograms = new HistogramMeterRegistry(MeterSpecs.TIMER_NAMES);
	private final SettableClock clock = new SettableClock();
	private Account admin;
	private UUID projectId;
	private Instant firstWindowEnd;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		provisioner.provision();
		admin = accounts().signUpAdmin();
		projectId = jdbcTemplate.queryForObject("SELECT p.id FROM projects p JOIN orgs o ON o.id = p.org_id WHERE o.system",
			UUID.class);
		registry.add(new SimpleMeterRegistry());
		registry.add(histograms);
		firstWindowEnd = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(1, ChronoUnit.HOURS).plus(10, ChronoUnit.MINUTES);
		clock.set(firstWindowEnd);
	}

	private String name(String base) {
		return base + "_" + suffix;
	}

	private InternalMetricsPublisher publisher(IngestService service, MeterSpec... specs) {
		MeterCollector collector = new MeterCollector(registry, histograms, List.of(specs),
			ingestProperties.maxHistogramBuckets());
		return new InternalMetricsPublisher(List.of(collector), slowQueryRecorder, service, projectRepository, clock,
			TestProperties.monitoring(), ingestProperties);
	}

	private JsonNode query(String metric, String aggregation, String extra) throws Exception {
		String body = "{\"source\":\"metrics\",\"metric\":\"" + metric + "\",\"aggregation\":\"" + aggregation
			+ "\",\"interval\":\"1h\",\"from\":\"" + firstWindowEnd.minus(2, ChronoUnit.HOURS) + "\",\"to\":\""
			+ Instant.now().plus(1, ChronoUnit.HOURS) + "\"" + extra + "}";
		Reply reply = admin.client().post("/api/v1/projects/" + projectId + "/query", body);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private static double total(JsonNode response) {
		return values(response.get("series").get(0)).stream().filter((value) -> value != null)
			.mapToDouble(Double::doubleValue).sum();
	}

	private void recordMillis(Timer timer, int from, int to) {
		for (int millis = from; millis <= to; millis++) {
			timer.record(Duration.ofMillis(millis));
		}
	}

	@Test
	void histogramWindowsOfSeveralPublishesMergeIntoOneDistribution() throws Exception {
		InternalMetricsPublisher publisher = publisher(ingestService,
			MeterSpec.timer("http.server.requests", name("latency"), "uri"),
			MeterSpec.counter("prism.ingest.events", name("events")),
			MeterSpec.gauge("process.cpu.usage", name("cpu")));
		Timer timer = registry.timer("http.server.requests", "uri", "/api/v1/ingest", "status", "200");
		Gauge.builder("process.cpu.usage", () -> 0.25).register(registry);
		double ingestBatchesBefore = applicationRegistry.counter("prism.ingest.batches").count();
		double ingestEventsBefore = applicationRegistry.counter("prism.ingest.events").count();

		recordMillis(timer, 1, 500);
		registry.counter("prism.ingest.events").increment(5);
		assertThat(publisher.publish()).isEqualTo(3);
		clock.set(firstWindowEnd.plus(PERIOD));
		recordMillis(timer, 501, 1000);
		registry.counter("prism.ingest.events").increment(3);
		assertThat(publisher.publish()).isEqualTo(3);

		for (var percentile : List.of(50.0, 95.0, 99.0)) {
			double expected = percentile * 10;
			JsonNode response = query(name("latency"), "p" + (int) (double) percentile,
				",\"filters\":[{\"property\":\"uri\",\"op\":\"eq\",\"value\":\"/api/v1/ingest\"}]");
			assertThat(values(response.get("series").get(0)).stream().filter((value) -> value != null).findFirst()
				.orElseThrow()).as("p" + percentile).isCloseTo(expected, within(expected * 0.025));
		}
		// 1000 samples over the two 30s windows covered (60s) is 1000 / 60 per second, i.e. 60000 per hour.
		assertThat(total(query(name("latency"), "rate", ",\"per\":\"1h\""))).isEqualTo(60000.0);
		assertThat(total(query(name("events"), "sum", ""))).isEqualTo(8.0);
		assertThat(total(query(name("cpu"), "latest", ""))).isEqualTo(0.25);
		assertThat(applicationRegistry.counter("prism.ingest.batches").count()).as("client ingest meters are untouched")
			.isEqualTo(ingestBatchesBefore);
		assertThat(applicationRegistry.counter("prism.ingest.events").count()).isEqualTo(ingestEventsBefore);
		List<GenericRecord> kinds = clickHouse.queryAll("SELECT metric, toString(kind) AS kind FROM metric_series "
			+ "WHERE project_id = '" + projectId + "' AND metric LIKE '%\\_" + suffix + "' GROUP BY metric, kind");
		assertThat(kinds).extracting((row) -> row.getString("metric") + ":" + row.getString("kind"))
			.containsExactlyInAnyOrder(name("latency") + ":histogram", name("events") + ":counter",
				name("cpu") + ":gauge");
	}

	@Test
	void everyShippedSpecNamesAMeterTheApplicationRegistersWithTheExpectedType() throws Exception {
		// These meters register on first use, so the test drives the real code that owns each of them.
		ingestMetrics.recordBatch(1);
		ingestMetrics.recordEvents(1, List.of(new RejectedEvent(0, "invalid_event", "rejected for the test")));
		ingestMetrics.recordBatchRejected("invalid_batch");
		ingestMetrics.recordMetricsRejected(List.of(new RejectedMetric(0, "invalid_metric", "rejected for the test")));
		clickHouseMetrics.stop(clickHouseMetrics.start(), ClickHouseMetrics.QUERY, true);
		// The GC meter appears only once a collection has run, so each retry forces one.
		Await.untilAsserted(() -> {
			System.gc();
			for (MeterSpec spec : MeterSpecs.ALL) {
				assertThat(applicationRegistry.find(spec.meterName()).meters()).as(spec.meterName()).isNotEmpty()
					.allSatisfy((meter) -> assertThat(switch (spec.kind()) {
						case GAUGE -> meter instanceof Gauge;
						case COUNTER -> meter instanceof Counter || meter instanceof FunctionCounter;
						case TIMER -> meter instanceof Timer;
					}).as(spec.meterName() + " as " + spec.kind()).isTrue());
			}
		});
	}

	@Test
	void aFailedWriteIsRetriedWithTheSameTokenAndNothingIsCountedTwice() throws Exception {
		IngestService failing = spy(ingestService);
		doThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ingest_unavailable", "down")).doCallRealMethod()
			.when(failing).ingestInternal(any(), anyInt(), any(), any(), any());
		InternalMetricsPublisher publisher = publisher(failing,
			MeterSpec.timer("http.server.requests", name("latency"), "uri"),
			MeterSpec.counter("prism.ingest.events", name("events")));
		Timer timer = registry.timer("http.server.requests", "uri", "/api/v1/ingest");

		recordMillis(timer, 1, 100);
		registry.counter("prism.ingest.events").increment(5);
		assertThat(publisher.publish()).as("the write failed").isZero();
		clock.set(firstWindowEnd.plus(PERIOD));
		recordMillis(timer, 101, 200);
		registry.counter("prism.ingest.events").increment(2);
		assertThat(publisher.publish()).as("both batches are stored, oldest first").isEqualTo(4);

		ArgumentCaptor<UUID> tokens = ArgumentCaptor.forClass(UUID.class);
		verify(failing, times(3)).ingestInternal(eq(projectId), anyInt(), tokens.capture(), any(), any());
		assertThat(tokens.getAllValues().get(1)).isEqualTo(tokens.getAllValues().get(0));
		assertThat(tokens.getAllValues().get(2)).isNotEqualTo(tokens.getAllValues().get(0));
		assertThat(total(query(name("events"), "sum", ""))).isEqualTo(7.0);
		// 200 samples over the two 30s windows covered (60s) is 200 / 60 per second, i.e. 12000 per hour.
		assertThat(total(query(name("latency"), "rate", ",\"per\":\"1h\""))).isEqualTo(12000.0);
		clock.set(firstWindowEnd.plus(PERIOD.multipliedBy(2)));
		assertThat(publisher.publish()).as("nothing new").isZero();
	}

	@Test
	void pointsBeyondTheSeriesLimitAreFoldedIntoTheOverflowSeries() throws Exception {
		InternalMetricsPublisher publisher = publisher(ingestService,
			MeterSpec.counter("prism.ingest.rejected", name("rejected"), "code"));
		for (int code = 0; code < 6; code++) {
			registry.counter("prism.ingest.rejected", "code", "code_" + code).increment();
		}

		assertThat(publisher.publish()).isEqualTo(6);

		assertThat(total(query(name("rejected"), "sum", ""))).isEqualTo(6.0);
		List<GenericRecord> overflow = clickHouse.queryAll("SELECT count() AS series FROM metric_series WHERE project_id = '"
			+ projectId + "' AND metric = '" + name("rejected") + "' AND mapContains(labels, '__overflow__')");
		assertThat(overflow.getFirst().getLong("series")).isPositive();
	}

	private static final class SettableClock extends Clock {

		private Instant now = Instant.EPOCH;

		void set(Instant instant) {
			now = instant;
		}

		@Override
		public ZoneId getZone() {
			return ZoneId.of("UTC");
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
