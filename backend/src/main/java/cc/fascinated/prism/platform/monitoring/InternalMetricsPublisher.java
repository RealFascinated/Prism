package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.ingest.service.IngestService;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Writes a snapshot of Prism's own meters, the ClickHouse and Postgres figures of the instance and the slow queries
 * since the last run into the internal project, through the same ingest path the API uses and
 * in-process, without an API key. Meter growth is only counted as published once the write succeeded, so an outage of
 * ClickHouse delays the numbers instead of losing them. Instance figures are gauges and the slow queries are drained
 * when taken, so a failed write drops that one sample.
 */
@Component
@ConditionalOnProperty(prefix = "prism.metrics.internal", name = "enabled", havingValue = "true", matchIfMissing = true)
public class InternalMetricsPublisher {

	private static final Logger LOGGER = LoggerFactory.getLogger(InternalMetricsPublisher.class);

	private final MetricEventCollector collector;
	private final ClickHouseStatsCollector clickHouseStats;
	private final PostgresStatsCollector postgresStats;
	private final SlowQueryRecorder slowQueryRecorder;
	private final IngestService ingestService;
	private final ProjectRepository projectRepository;
	private final Clock clock;
	private final long periodMillis;

	public InternalMetricsPublisher(MetricEventCollector collector, ClickHouseStatsCollector clickHouseStats,
		PostgresStatsCollector postgresStats, SlowQueryRecorder slowQueryRecorder, IngestService ingestService,
		ProjectRepository projectRepository, Clock clock, MonitoringProperties properties) {
		this.collector = collector;
		this.clickHouseStats = clickHouseStats;
		this.postgresStats = postgresStats;
		this.slowQueryRecorder = slowQueryRecorder;
		this.ingestService = ingestService;
		this.projectRepository = projectRepository;
		this.clock = clock;
		this.periodMillis = properties.publishInterval().toMillis();
	}

	/**
	 * Takes one snapshot and stores it. Failures are logged and never thrown: the next run tries again with the
	 * growth that was not stored.
	 *
	 * @return how many events were stored
	 */
	public int publish() {
		try {
			Optional<ProjectRow> project = projectRepository.findSystemProject();
			if (project.isEmpty()) {
				return 0;
			}
			Instant sampleTime = sampleTime();
			List<ValidatedEvent> events = new ArrayList<>(collector.collect(sampleTime));
			events.addAll(clickHouseStats.collect(sampleTime));
			events.addAll(postgresStats.collect(sampleTime));
			events.addAll(slowQueryRecorder.drain());
			if (events.isEmpty()) {
				return 0;
			}
			ingestService.ingestInternal(project.get().getId(), project.get().getRetentionDays(), events);
			collector.commit();
			return events.size();
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not publish Prism's own metrics", exception);
			return 0;
		}
	}

	/**
	 * Rounds the clock down to the publish period, so every sample of a period carries the same timestamp whatever the
	 * scheduler's lag, and a chart bucket of one period or more always holds a sample.
	 */
	private Instant sampleTime() {
		long now = clock.millis();
		return Instant.ofEpochMilli(now - now % periodMillis);
	}
}
