package cc.fascinated.prism.analytics.usage.service;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.stereotype.Component;

/**
 * The per-project ingest counters kept in memory until the next flush. They are {@link LongAdder}s, so concurrent
 * ingest requests never contend on one counter. These are plain counters, not a cache: nothing reads them to answer a
 * request.
 */
@Component
public class UsageCounters {

	private final ConcurrentHashMap<UUID, ProjectCounters> countersByProject = new ConcurrentHashMap<>();

	/**
	 * Counts one authenticated ingest request.
	 *
	 * @param projectId the project the API key belongs to
	 * @param rawBytes size of the request body after decompression
	 */
	public void recordBatch(UUID projectId, long rawBytes) {
		ProjectCounters counters = countersOf(projectId);
		counters.batches.increment();
		counters.rawBytes.add(rawBytes);
	}

	/**
	 * Counts the outcome of validating one batch.
	 *
	 * @param projectId the project
	 * @param accepted events that were accepted
	 * @param rejected events that were refused
	 */
	public void recordEvents(UUID projectId, long accepted, long rejected) {
		ProjectCounters counters = countersOf(projectId);
		counters.events.add(accepted);
		counters.rejectedEvents.add(rejected);
	}

	/**
	 * Counts the metric points accepted from one batch.
	 *
	 * @param projectId the project
	 * @param accepted metric points that were accepted
	 */
	public void recordMetrics(UUID projectId, long accepted) {
		countersOf(projectId).metrics.add(accepted);
	}

	/**
	 * Takes everything counted so far and resets the counters. A count added while this runs lands in either this
	 * result or the next one, never in neither.
	 *
	 * @return the counts per project; projects with nothing counted are left out
	 */
	public Map<UUID, UsageTotals> drain() {
		Map<UUID, UsageTotals> drained = new HashMap<>();
		countersByProject.forEach((projectId, counters) -> {
			UsageTotals totals = new UsageTotals(counters.events.sumThenReset(), counters.rawBytes.sumThenReset(),
				counters.batches.sumThenReset(), counters.rejectedEvents.sumThenReset(), counters.metrics.sumThenReset());
			if (!isEmpty(totals)) {
				drained.put(projectId, totals);
			}
		});
		return drained;
	}

	/**
	 * Adds counts back after a flush failed, so the next flush writes them.
	 *
	 * @param projectId the project
	 * @param totals the counts that were drained but not stored
	 */
	public void restore(UUID projectId, UsageTotals totals) {
		ProjectCounters counters = countersOf(projectId);
		counters.events.add(totals.events());
		counters.rawBytes.add(totals.rawBytes());
		counters.batches.add(totals.batches());
		counters.rejectedEvents.add(totals.rejectedEvents());
		counters.metrics.add(totals.metrics());
	}

	/**
	 * Reads the counts waiting for the next flush without resetting them.
	 *
	 * @param projectId the project
	 * @return the pending counts; all zero for an unknown project
	 */
	public UsageTotals pending(UUID projectId) {
		ProjectCounters counters = countersByProject.get(projectId);
		if (counters == null) {
			return new UsageTotals(0, 0, 0, 0, 0);
		}
		return new UsageTotals(counters.events.sum(), counters.rawBytes.sum(), counters.batches.sum(),
			counters.rejectedEvents.sum(), counters.metrics.sum());
	}

	/**
	 * Tells whether nothing was counted.
	 *
	 * @param totals the counts to check
	 * @return true when every count is zero
	 */
	public static boolean isEmpty(UsageTotals totals) {
		return totals.events() == 0 && totals.rawBytes() == 0 && totals.batches() == 0 && totals.rejectedEvents() == 0
			&& totals.metrics() == 0;
	}

	private ProjectCounters countersOf(UUID projectId) {
		ProjectCounters counters = countersByProject.get(projectId);
		return counters != null ? counters : countersByProject.computeIfAbsent(projectId, (id) -> new ProjectCounters());
	}

	private static final class ProjectCounters {

		private final LongAdder events = new LongAdder();
		private final LongAdder rawBytes = new LongAdder();
		private final LongAdder batches = new LongAdder();
		private final LongAdder rejectedEvents = new LongAdder();
		private final LongAdder metrics = new LongAdder();
	}
}
