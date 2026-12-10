package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SlowQueryRecorderTests {

	private static final String TEMPLATE = "SELECT count() FROM events WHERE project_id = {projectId:UUID} "
		+ "AND event_name = {eventName:String} AND timestamp >= {from:Int64} AND timestamp < {to:Int64}";
	private static final Map<String, Object> PARAMETERS = Map.of("projectId", "0b8f7a3e-0000-4000-8000-000000000001",
		"eventName", "secret-event-name", "from", 1_000L, "to", 4_600L);
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-04T10:00:00Z"), ZoneOffset.UTC);

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

	private SlowQueryRecorder recorder(boolean enabled, int maxPerInterval) {
		QueryProperties queryProperties = new QueryProperties(Duration.ofDays(400), 2000, 720, 50, 3, 10, 100,
			1000000L, Duration.ofSeconds(10), 2147483648L, 1000000000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), maxPerInterval);
		MonitoringProperties monitoringProperties = new MonitoringProperties(Duration.ofSeconds(30),
			Duration.ofMinutes(5), new MonitoringProperties.Internal(enabled, 30));
		return new SlowQueryRecorder(queryProperties, monitoringProperties, CLOCK, registry);
	}

	@Test
	void recordsOnlyQueriesAtOrOverTheThreshold() {
		SlowQueryRecorder recorder = recorder(true, 10);

		recorder.record(TEMPLATE, PARAMETERS, Duration.ofMillis(499));
		recorder.record(TEMPLATE, PARAMETERS, Duration.ofMillis(500));

		List<ValidatedEvent> events = recorder.drain();
		assertThat(events).hasSize(1);
		assertThat(events.getFirst().eventName()).isEqualTo("query_slow");
		assertThat(events.getFirst().value()).isEqualTo(500.0);
		assertThat(events.getFirst().properties()).containsEntry("duration_ms", 500L)
			.containsEntry("project_id", "0b8f7a3e-0000-4000-8000-000000000001")
			.containsEntry("range_seconds", 3_600L);
	}

	@Test
	void storesTheSqlTemplateAndNeverAParameterValue() {
		SlowQueryRecorder recorder = recorder(true, 10);

		recorder.record(TEMPLATE, PARAMETERS, Duration.ofSeconds(2));

		ValidatedEvent event = recorder.drain().getFirst();
		assertThat(event.properties()).containsEntry("sql", TEMPLATE);
		assertThat(event.properties().values().toString()).doesNotContain("secret-event-name");
	}

	@Test
	void cutsALongTemplateToTheStringLimit() {
		SlowQueryRecorder recorder = recorder(true, 10);

		recorder.record("x".repeat(SlowQueryRecorder.MAX_SQL_LENGTH + 500), PARAMETERS, Duration.ofSeconds(2));

		assertThat((String) recorder.drain().getFirst().properties().get("sql"))
			.hasSize(SlowQueryRecorder.MAX_SQL_LENGTH);
	}

	@Test
	void keepsAtMostTheConfiguredNumberPerIntervalAndCountsTheRest() {
		SlowQueryRecorder recorder = recorder(true, 2);

		for (int run = 0; run < 5; run++) {
			recorder.record(TEMPLATE, PARAMETERS, Duration.ofSeconds(1));
		}

		assertThat(recorder.drain()).hasSize(2);
		assertThat(registry.counter(MeterNames.QUERY_SLOW_DROPPED).count()).isEqualTo(3.0);
		recorder.record(TEMPLATE, PARAMETERS, Duration.ofSeconds(1));
		assertThat(recorder.drain()).hasSize(1);
	}

	@Test
	void ignoresStatementsWithoutAProjectAndRecordsNothingWhenSelfMonitoringIsOff() {
		recorder(true, 10).record("SELECT 1", Map.of(), Duration.ofSeconds(5));
		SlowQueryRecorder disabled = recorder(false, 10);
		disabled.record(TEMPLATE, PARAMETERS, Duration.ofSeconds(5));

		assertThat(recorder(true, 10).drain()).isEmpty();
		assertThat(disabled.drain()).isEmpty();
	}
}
