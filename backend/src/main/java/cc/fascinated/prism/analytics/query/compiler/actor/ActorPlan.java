package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import java.util.List;
import java.util.UUID;

/**
 * A validated, immutable actor query. It says what to count and over which days, but nothing about the pinned snapshot:
 * {@link ActorQueryCompiler#compile} binds the project's coverage later.
 *
 * @param projectId        the authorized project, from the session
 * @param kind             the actor kind
 * @param metrics          the metrics requested, all of one family
 * @param qualifyingNames  the event names that make an actor active; empty counts every event of the kind
 * @param firstActivityNames the pack's first-activity event names, which entries are counted from
 * @param partitionKey     the property key that splits the kind's sessions, or {@code null} when the kind has none
 * @param partitionValue   the one partition the query selects, or {@code null} for every partition
 * @param partitionNames   the names other than the partition value that the partition's proxied events carry, empty when none
 * @param window           the UTC days reported
 * @param horizonDays      the cohort horizons in days, empty for a daily query
 * @param retentionDays    the project's retention in days
 * @param acquisitionDimension the first-touch dimension cohorts are grouped by, or {@code null}
 * @param acquisitionValue the one acquisition group selected, or {@code null} for every group
 * @param activityStreamIds the streams whose sessions carry backend activity, so their active time is known
 * @param streamId         the one stream sessions and lifecycle are read from, or {@code null} for every stream
 * @param sessionMode      whether session duration measures observed extent or connected time
 * @param actorId          the one actor the sessions are read for, or {@code null} for every actor
 * @param segmentCondition the compiled segment predicate, over the membership rows' {@code actor_id}, or {@code null}
 *                         when the query counts every actor
 */
public record ActorPlan(UUID projectId, String kind, List<ActorMetric> metrics, List<String> qualifyingNames,
	List<String> firstActivityNames, String partitionKey, String partitionValue, List<String> partitionNames, ActorWindow window,
	List<Integer> horizonDays, int retentionDays, String acquisitionDimension, ActorAcquisitionValue acquisitionValue,
	List<String> activityStreamIds, String streamId, Mode sessionMode, String actorId, String segmentCondition) {

	/**
	 * @return the shape of the query, which every metric shares
	 */
	public ActorFamily family() {
		return this.metrics.getFirst().family();
	}
}
