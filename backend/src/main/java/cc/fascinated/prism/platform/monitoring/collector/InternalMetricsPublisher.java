package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.service.IngestService;
import cc.fascinated.prism.platform.monitoring.MonitoringProperties;
import cc.fascinated.prism.platform.monitoring.SlowQueryRecorder;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Writes Prism's own meters, the ClickHouse and Postgres figures of the instance and the slow queries since the last
 * run into the internal project, as metric points and events, in-process through the ingest writers and without an API
 * key.
 * <p>
 * Every run freezes what it collected into a {@link StagedBatch} and then writes the waiting batches oldest first. A
 * batch that fails stays and is retried with the same token, while new runs keep collecting and queue behind it;
 * counter baselines and cursors advance only when their batch was stored. When more than
 * {@value #MAX_PENDING_BATCHES} batches are waiting they are given up and the staged state returns to the last stored
 * one, so the next batch covers the whole gap. Timer observations are the exception: they were taken out of their
 * meters when collected and are lost with a given-up batch.
 */
@Component
@ConditionalOnProperty(prefix = "prism.metrics.internal", name = "enabled", havingValue = "true", matchIfMissing = true)
public class InternalMetricsPublisher {

	static final int MAX_PENDING_BATCHES = 20;

	private static final Logger LOGGER = LoggerFactory.getLogger(InternalMetricsPublisher.class);

	private final List<PointCollector> collectors;
	private final SlowQueryRecorder slowQueryRecorder;
	private final IngestService ingestService;
	private final ProjectRepository projectRepository;
	private final Clock clock;
	private final Duration period;
	private final Duration maxWindow;
	private final Deque<StagedBatch> pending = new ArrayDeque<>();
	private final StagedValue<Instant> windowStart;

	public InternalMetricsPublisher(List<PointCollector> collectors, SlowQueryRecorder slowQueryRecorder,
		IngestService ingestService, ProjectRepository projectRepository, Clock clock, MonitoringProperties properties,
		IngestProperties ingestProperties) {
		this.collectors = collectors;
		this.slowQueryRecorder = slowQueryRecorder;
		this.ingestService = ingestService;
		this.projectRepository = projectRepository;
		this.clock = clock;
		this.period = properties.publishInterval();
		this.maxWindow = ingestProperties.maxMetricWindow();
		this.windowStart = new StagedValue<>(sampleTime().minus(period));
	}

	/**
	 * Collects one batch and writes every batch that is waiting. Failures are logged and never thrown: the batch that
	 * could not be stored is tried again on the next run.
	 *
	 * @return how many points and events were stored
	 */
	public synchronized int publish() {
		try {
			Optional<ProjectRow> project = projectRepository.findSystemProject();
			if (project.isEmpty()) {
				return 0;
			}
			stage();
			return write(project.get());
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not publish Prism's own metrics", exception);
			return 0;
		}
	}

	private void stage() {
		if (pending.size() >= MAX_PENDING_BATCHES) {
			LOGGER.warn("Giving up {} batches of Prism's own metrics that could not be stored", pending.size());
			pending.clear();
			collectors.forEach(PointCollector::rollback);
			windowStart.rollback();
		}
		Instant end = sampleTime();
		Instant start = windowStart.staged();
		if (!end.isAfter(start)) {
			start = end.minusMillis(1);
		}
		if (Duration.between(start, end).compareTo(maxWindow) > 0) {
			start = end.minus(maxWindow);
		}
		MetricPoints points = new MetricPoints(start, end);
		for (PointCollector collector : collectors) {
			collector.collect(points);
		}
		windowStart.stage(end, points::onCommit);
		StagedBatch batch = new StagedBatch(UUID.randomUUID(), points.points(), slowQueryRecorder.drain(),
			points.commits());
		if (batch.isEmpty() && pending.isEmpty()) {
			batch.commit();
			return;
		}
		pending.addLast(batch);
	}

	private int write(ProjectRow project) {
		int stored = 0;
		while (!pending.isEmpty()) {
			StagedBatch batch = pending.peekFirst();
			try {
				if (!batch.isEmpty()) {
					ingestService.ingestInternal(project.getId(), project.getRetentionDays(), batch.token(),
						batch.events(), batch.metrics());
				}
			} catch (RuntimeException exception) {
				LOGGER.warn("Could not store Prism's own metrics, {} batches are waiting", pending.size(), exception);
				break;
			}
			batch.commit();
			pending.removeFirst();
			stored += batch.metrics().size() + batch.events().size();
		}
		return stored;
	}

	/**
	 * Rounds the clock down to the publish period, so every sample of a period carries the same timestamp whatever the
	 * scheduler's lag, and a chart bucket of one period or more always holds a sample.
	 */
	private Instant sampleTime() {
		long now = clock.millis();
		long periodMillis = period.toMillis();
		return Instant.ofEpochMilli(now - now % periodMillis);
	}
}
