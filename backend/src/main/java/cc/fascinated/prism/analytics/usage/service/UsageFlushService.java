package cc.fascinated.prism.analytics.usage.service;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Writes the in-memory usage counters to {@code project_usage}. Counts are attributed to the UTC day of the flush, so
 * a count made just before midnight can land on the next day. A flush that fails keeps its counts for the next one.
 */
@Service
public class UsageFlushService {

	private static final Logger LOGGER = LoggerFactory.getLogger(UsageFlushService.class);

	private final UsageCounters counters;
	private final ProjectUsageRepository repository;
	private final Clock clock;

	public UsageFlushService(UsageCounters counters, ProjectUsageRepository repository, Clock clock) {
		this.counters = counters;
		this.repository = repository;
		this.clock = clock;
	}

	/**
	 * Adds everything counted since the last flush to today's rows. A project whose write fails keeps its counts
	 * for the next flush; the other projects are still written.
	 */
	public synchronized void flush() {
		Map<UUID, UsageTotals> drained = counters.drain();
		LocalDate day = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
		for (Map.Entry<UUID, UsageTotals> entry : drained.entrySet()) {
			UsageTotals totals = entry.getValue();
			try {
				repository.add(entry.getKey(), day, totals.events(), totals.rawBytes(), totals.batches(),
					totals.rejectedEvents(), totals.metrics());
			} catch (RuntimeException exception) {
				LOGGER.warn("Could not store usage of project {}, will retry", entry.getKey(), exception);
				counters.restore(entry.getKey(), totals);
			}
		}
	}

	/**
	 * Flushes once more on graceful shutdown so the last counts are not lost.
	 */
	@PreDestroy
	void flushOnShutdown() {
		flush();
	}
}
