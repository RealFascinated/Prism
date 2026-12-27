package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A validated presence query. It names the measure, the requested range and the scope, and holds nothing about the
 * pinned snapshot: {@link ActorPresenceCompiler#compile} binds it to one.
 *
 * @param projectId            the authorized project, from the session
 * @param kind                 the actor kind
 * @param measure              the measure answered
 * @param qualifyingNames      the event names that make an actor active, across every stream of the kind
 * @param firstActivityNames   the pack's first-activity event names, which entries are counted from
 * @param partitionKey         the property key that splits the kind's sessions, or {@code null} when the kind has none
 * @param partitionValue       the one partition selected, or {@code null} for the network
 * @param byServer             whether a series is returned per partition instead of one for the selection
 * @param from                 the requested range start, inclusive, exact to the millisecond
 * @param to                   the requested range end, exclusive, exact to the millisecond
 * @param bucketFromMillis     the first bucket start, aligned to the interval; equal to {@code from} for other measures
 * @param bucketWidthMillis    the bucket width of a series, or 0 for other measures
 * @param bucketCount          how many buckets a series covers, or 0 for other measures
 * @param acquisitionDimension the first-touch dimension of an acquisition breakdown, or {@code null}
 * @param windowMembership     whether an acquisition breakdown counts only actors active in the range
 * @param limit                how many acquisition groups an acquisition breakdown lists
 * @param retentionDays        the project's retention in days
 */
public record ActorPresencePlan(UUID projectId, String kind, PresenceMeasure measure, List<String> qualifyingNames,
	List<String> firstActivityNames, String partitionKey, String partitionValue, boolean byServer, Instant from,
	Instant to, long bucketFromMillis, long bucketWidthMillis, int bucketCount, String acquisitionDimension,
	boolean windowMembership, int limit, int retentionDays) {

	/**
	 * @return whether the query reads one scope's partition rows rather than the network's actor rows
	 */
	public boolean partitionScope() {
		return this.partitionValue != null || this.byServer;
	}
}
