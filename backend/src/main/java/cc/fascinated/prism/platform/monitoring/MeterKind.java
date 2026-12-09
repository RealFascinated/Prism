package cc.fascinated.prism.platform.monitoring;

/**
 * How a meter turns into events: a gauge is sampled as it is, a counter reports what it grew by, and a timer reports
 * what it recorded, over the interval since the previous snapshot.
 */
enum MeterKind {
	GAUGE,
	COUNTER,
	TIMER
}
