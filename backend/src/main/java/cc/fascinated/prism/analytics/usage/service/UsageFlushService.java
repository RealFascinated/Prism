package cc.fascinated.prism.analytics.usage.service;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Writes the in-memory usage counters to {@code project_usage}. Counts are attributed to the UTC day of the flush, so
 * a count made just before midnight can land on the next day. Each bounded chunk of projects is written in one
 * statement and its own transaction; a chunk that fails keeps its counts for the next one.
 */
@Service
public class UsageFlushService {

	private static final Logger LOGGER = LoggerFactory.getLogger(UsageFlushService.class);
	private static final int PROJECTS_PER_WRITE = 500;

	private final UsageCounters counters;
	private final ProjectUsageRepository repository;
	private final Clock clock;

	public UsageFlushService(UsageCounters counters, ProjectUsageRepository repository, Clock clock) {
		this.counters = counters;
		this.repository = repository;
		this.clock = clock;
	}

	/**
	 * Adds everything counted since the last flush to today's rows, one bounded set-based write per chunk. A project of
	 * a chunk whose write fails keeps its counts for the next flush; the other chunks are still written.
	 */
	public synchronized void flush() {
		Map<UUID, UsageTotals> drained = new TreeMap<>(counters.drain());
		LocalDate day = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
		List<Map.Entry<UUID, UsageTotals>> entries = new ArrayList<>(drained.entrySet());
		for (int start = 0; start < entries.size(); start += PROJECTS_PER_WRITE) {
			List<Map.Entry<UUID, UsageTotals>> chunk = entries.subList(start,
				Math.min(start + PROJECTS_PER_WRITE, entries.size()));
			try {
				repository.addAll(day, projectIds(chunk), events(chunk), rawBytes(chunk), batches(chunk),
					rejectedEvents(chunk), metrics(chunk));
			} catch (RuntimeException exception) {
				for (Map.Entry<UUID, UsageTotals> entry : chunk) {
					LOGGER.warn("Could not store usage of project {}, will retry", entry.getKey(), exception);
					counters.restore(entry.getKey(), entry.getValue());
				}
			}
		}
	}

	private static UUID[] projectIds(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().map(Map.Entry::getKey).toArray(UUID[]::new);
	}

	private static long[] events(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().mapToLong((entry) -> entry.getValue().events()).toArray();
	}

	private static long[] rawBytes(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().mapToLong((entry) -> entry.getValue().rawBytes()).toArray();
	}

	private static long[] batches(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().mapToLong((entry) -> entry.getValue().batches()).toArray();
	}

	private static long[] rejectedEvents(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().mapToLong((entry) -> entry.getValue().rejectedEvents()).toArray();
	}

	private static long[] metrics(List<Map.Entry<UUID, UsageTotals>> chunk) {
		return chunk.stream().mapToLong((entry) -> entry.getValue().metrics()).toArray();
	}

	/**
	 * Flushes once more on graceful shutdown so the last counts are not lost.
	 */
	@PreDestroy
	void flushOnShutdown() {
		flush();
	}
}
