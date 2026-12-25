package cc.fascinated.prism.analytics.query.compiler.actor;

/**
 * The two shapes of actor query: per-day membership over a window, and cohorts anchored on their first observed day.
 */
public enum ActorFamily {
	DAILY,
	COHORT,
	/** Session totals over a window: counts, starters and closed-session lengths. */
	SESSION,
	/** Per-day lifecycle series: connected and active time, online now and peak. */
	LIFECYCLE,
	/** One row over the whole window: each actor's first and last observed time, clipped to the window's end. */
	OBSERVED
}
