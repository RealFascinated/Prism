package cc.fascinated.prism.platform.monitoring.collector;

/**
 * How a meter turns into a metric: a gauge is sampled as it is, a counter becomes a counter point with what it grew
 * by, and a timer becomes a histogram of what it recorded, over the interval since the previous snapshot.
 */
enum MeterKind {
	GAUGE,
	COUNTER,
	TIMER
}
