package cc.fascinated.prism.client;

import cc.fascinated.prism.client.delivery.DeliveryCounts;
import java.util.concurrent.atomic.AtomicLong;

/** A pair of event and metric counters that only grow, shared by the client's statistics. */
final class DeliveryCounter {

	private final AtomicLong events = new AtomicLong();
	private final AtomicLong metrics = new AtomicLong();

	/**
	 * Adds to both counts.
	 *
	 * @param eventCount events to add, negative to subtract
	 * @param metricCount metric points to add, negative to subtract
	 */
	void add(long eventCount, long metricCount) {
		events.addAndGet(eventCount);
		metrics.addAndGet(metricCount);
	}

	/**
	 * Reads both counts.
	 *
	 * @return the counts as an immutable value
	 */
	DeliveryCounts snapshot() {
		return new DeliveryCounts(events.get(), metrics.get());
	}
}
