package cc.fascinated.prism.analytics.query.compiler;

/**
 * The two shapes of actor query: per-day membership over a window, and cohorts anchored on their first observed day.
 */
public enum ActorFamily {
	DAILY,
	COHORT
}
