package cc.fascinated.prism.analytics.query.compiler.actor;

/**
 * The whole-window retention of one group at one horizon.
 *
 * @param horizon         the horizon in days
 * @param cohortSize      the summed entrants of the mature cohorts, or {@code null} when none is mature
 * @param retainedActors  the summed returned actors of the mature cohorts, or {@code null} when none is mature
 * @param retention       retained actors over cohort size, in [0, 1], or {@code null} when none is mature
 * @param immatureCohorts cohorts whose outcome day is not settled at the watermark, left out of the ratio
 * @param truncatedCohorts cohorts that start before the retained history, left out of the ratio
 */
public record ActorWholeRangeRetention(int horizon, Long cohortSize, Long retainedActors, Double retention,
	long immatureCohorts, long truncatedCohorts) {
}
