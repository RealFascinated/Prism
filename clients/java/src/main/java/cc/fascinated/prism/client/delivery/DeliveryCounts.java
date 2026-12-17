package cc.fascinated.prism.client.delivery;

/**
 * Event and metric counts of one delivery figure, kept apart because the server accounts for them separately.
 *
 * @param events number of events
 * @param metrics number of aggregated metric points
 */
public record DeliveryCounts(long events, long metrics) {

	/**
	 * Adds the events and the metric points together.
	 *
	 * @return the sum of both counts
	 */
	public long total() {
		return events + metrics;
	}
}
