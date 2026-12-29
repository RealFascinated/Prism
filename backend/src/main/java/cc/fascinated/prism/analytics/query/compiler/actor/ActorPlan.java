package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.tile.TileFamily;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorPlace;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A validated, immutable actor query. It says what to count and over which days, but nothing about the pinned snapshot:
 * {@link ActorQueryCompiler#compile} binds the project's coverage later.
 *
 * @param projectId        the authorized project, from the session
 * @param kind             the actor kind
 * @param metrics          the metrics requested, all of one family
 * @param qualifyingNames  the event names that make an actor active; empty counts every event of the kind
 * @param activeDays       which observed days make an actor active, matching the qualifying names
 * @param partitionKey     the property key that splits the kind's sessions, or {@code null} when the kind has none
 * @param partitionValue   the one partition the query selects, or {@code null} for every partition
 * @param partitionNames   the names other than the partition value that the partition's proxied events carry, empty when none
 * @param window           the UTC days reported
 * @param horizonDays      the cohort horizons in days, empty for a daily query
 * @param retentionDays    the project's retention in days
 * @param acquisitionDimension the first-touch dimension cohorts are grouped by, or {@code null}
 * @param acquisitionValue the one acquisition group selected, or {@code null} for every group
 * @param streamIds        every stream of the kind, in the order of its rules
 * @param activityStreamIds the streams whose sessions carry backend activity, so their active time is known
 * @param streamId         the one stream sessions and lifecycle are read from, or {@code null} for every stream
 * @param actorId          the one actor the sessions are read for, or {@code null} for every actor
 * @param segmentCondition the compiled segment predicate, over the membership rows' {@code actor_id}, or {@code null}
 *                         when the query counts every actor
 */
public record ActorPlan(UUID projectId, String kind, List<ActorMetric> metrics, List<String> qualifyingNames,
	ActorDays activeDays, String partitionKey, String partitionValue, List<String> partitionNames,
	ActorWindow window, List<Integer> horizonDays, int retentionDays,
	String acquisitionDimension, ActorAcquisitionValue acquisitionValue, List<String> streamIds,
	List<String> activityStreamIds, String streamId, String actorId, String segmentCondition) {

	/**
	 * @param condition a compiled segment predicate
	 * @return the same query over the actors that match it
	 */
	ActorPlan withSegment(String condition) {
		return new ActorPlan(projectId, kind, metrics, qualifyingNames, activeDays, partitionKey, partitionValue, partitionNames,
			window, horizonDays, retentionDays, acquisitionDimension, acquisitionValue, streamIds, activityStreamIds, streamId,
			actorId, condition);
	}

	/**
	 * @return where the query looks
	 */
	public ActorPlace place() {
		return ActorPlace.of(this.partitionValue, this.partitionNames);
	}

	/**
	 * Tells whether the stored counts over all actors answer the plan, so that no actor has to be read. They know the days
	 * of actors for everybody and for one partition under the names it had when they were built, and only from the oldest
	 * stored day on. Groups by acquisition exist for entrants and those that came back, not for churn.
	 *
	 * @param scan the days that are read
	 * @return whether nothing but {@code actor_tiles} is needed
	 */
	public boolean isCounted(ActorScan scan) {
		return switch (this.family()) {
			case SESSION, LIFECYCLE -> true;
			case OBSERVED -> false;
			case DAILY, COHORT -> this.segmentCondition == null && scan.scanFrom().equals(scan.pins().floor())
				&& scan.pins().routedNames().namesOf(this.partitionValue).equals(Set.copyOf(this.partitionNames))
				&& (this.acquisitionDimension == null
					|| !this.metrics.contains(ActorMetric.CHURN) && TileFamily.hasSplits(this.daySelection()));
		};
	}

	/**
	 * @return the stored counts of the sessions the plan is about, a selection of {@link TileFamily}
	 */
	public int sessionSelection() {
		return this.streamId == null || this.streamIds.size() < 2 ? TileFamily.EVERYTHING
			: TileFamily.selectionOfStream(this.streamIds.indexOf(this.streamId));
	}

	/**
	 * @return the stored counts of the active days the plan is about, a selection of {@link TileFamily}
	 */
	public int daySelection() {
		if (this.activeDays.activity()) {
			return TileFamily.ACTIVITY_DAYS;
		}
		return this.activeDays.streams() == 0 || this.streamIds.size() < 2 ? TileFamily.EVERYTHING
			: TileFamily.selectionOfStream(Integer.numberOfTrailingZeros(this.activeDays.streams()));
	}

	/**
	 * @return the shape of the query, which every metric shares
	 */
	public ActorFamily family() {
		return this.metrics.getFirst().family();
	}
}
