package cc.fascinated.prism.analytics.usage.service;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The per-project ingest counters kept in memory until the next flush. Updates run inside the map's per-key atomic
 * compute, so concurrent ingest requests lose no count, and a drain detaches each project's entry so idle or deleted
 * projects do not stay in memory. These are plain counters, not a cache: nothing reads them to answer a request.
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
		countersByProject.compute(projectId, (id, existing) -> {
			ProjectCounters counters = existing != null ? existing : new ProjectCounters();
			counters.batches += 1;
			counters.rawBytes += rawBytes;
			return counters;
		});
	}

	/**
	 * Counts the outcome of validating one batch.
	 *
	 * @param projectId the project
	 * @param accepted events that were accepted
	 * @param rejected events that were refused
	 */
	public void recordEvents(UUID projectId, long accepted, long rejected) {
		countersByProject.compute(projectId, (id, existing) -> {
			ProjectCounters counters = existing != null ? existing : new ProjectCounters();
			counters.events += accepted;
			counters.rejectedEvents += rejected;
			return counters;
		});
	}

	/**
	 * Counts the metric points accepted from one batch.
	 *
	 * @param projectId the project
	 * @param accepted metric points that were accepted
	 */
	public void recordMetrics(UUID projectId, long accepted) {
		countersByProject.compute(projectId, (id, existing) -> {
			ProjectCounters counters = existing != null ? existing : new ProjectCounters();
			counters.metrics += accepted;
			return counters;
		});
	}

	/**
	 * Takes everything counted so far, resets the counters and removes the drained project entries. A count added
	 * while this runs lands in either this result or the next one, never in neither.
	 *
	 * @return the counts per project; projects with nothing counted are left out
	 */
	public Map<UUID, UsageTotals> drain() {
		Map<UUID, UsageTotals> drained = new HashMap<>();
		for (UUID projectId : List.copyOf(countersByProject.keySet())) {
			countersByProject.computeIfPresent(projectId, (id, counters) -> {
				UsageTotals totals = counters.snapshot();
				if (!isEmpty(totals)) {
					drained.put(projectId, totals);
				}
				return null;
			});
		}
		return drained;
	}

	/**
	 * Adds counts back after a flush failed, so the next flush writes them.
	 *
	 * @param projectId the project
	 * @param totals the counts that were drained but not stored
	 */
	public void restore(UUID projectId, UsageTotals totals) {
		countersByProject.compute(projectId, (id, existing) -> {
			ProjectCounters counters = existing != null ? existing : new ProjectCounters();
			counters.events += totals.events();
			counters.rawBytes += totals.rawBytes();
			counters.batches += totals.batches();
			counters.rejectedEvents += totals.rejectedEvents();
			counters.metrics += totals.metrics();
			return counters;
		});
	}

	/**
	 * Drops a project's counts that were not flushed yet, when its stored data is wiped, so no usage is written for data
	 * that no longer exists.
	 *
	 * @param projectId the project
	 */
	public void forgetProject(UUID projectId) {
		countersByProject.remove(projectId);
	}

	private static boolean isEmpty(UsageTotals totals) {
		return totals.events() == 0 && totals.rawBytes() == 0 && totals.batches() == 0 && totals.rejectedEvents() == 0
			&& totals.metrics() == 0;
	}

	private static final class ProjectCounters {

		private long events;
		private long rawBytes;
		private long batches;
		private long rejectedEvents;
		private long metrics;

		private UsageTotals snapshot() {
			return new UsageTotals(events, rawBytes, batches, rejectedEvents, metrics);
		}
	}
}
