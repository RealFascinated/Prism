package cc.fascinated.prism.platform.monitoring.collector;

/**
 * A source of metric points for the internal project. State that depends on what was already published (counter
 * baselines, query log cursors) is staged with {@link StagedValue}, so a collection never loses growth when the write
 * fails.
 */
interface PointCollector {

	/**
	 * Adds the points of the window to the batch and registers the actions that commit the state this collection
	 * advanced.
	 *
	 * @param points the batch under construction
	 */
	void collect(MetricPoints points);

	/**
	 * Drops the staged state back to what was committed, because the batches that carried it were given up. Collectors
	 * that stage nothing keep this default.
	 */
	default void rollback() {
	}
}
