package cc.fascinated.prism.analytics.query.compiler.actor.retention;

/**
 * The whole-window retention of one group at one horizon.
 *
 * @param horizon         the horizon in days
 * @param cohortSize      the summed entrants of every cohort the retained history covers, mature or not, or {@code null}
 *                        when the whole range starts before the history
 * @param retainedActors  the summed returned actors of the mature cohorts, or {@code null} when none is mature
 * @param retention       retained actors over the mature cohorts' entrants, in [0, 1], or {@code null} when none is mature
 * @param immatureCohorts cohorts whose outcome day is not settled at the watermark, left out of the retention figures
 * @param truncatedCohorts cohorts that start before the retained history, left out of the ratio
 */
public record ActorWholeRangeRetention(int horizon, Long cohortSize, Long retainedActors, Double retention,
	long immatureCohorts, long truncatedCohorts) {
}
