package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One version of a session as stored in {@code actor_sessions}. Times are epoch milliseconds, the unit the replay works
 * in. A tombstone is a version with {@code superseded} set and the data of the version it replaces.
 *
 * @param projectId the project the session belongs to
 * @param actorKind the actor kind the session belongs to
 * @param actorId the actor the session belongs to
 * @param streamId the lifecycle stream the session came from, or the empty string when unknown or not a stream
 * @param scope whether the session counts for the whole actor or for one partition
 * @param partitionKey the partition, or the empty string at actor scope
 * @param publishRevision the revision that wrote this version
 * @param superseded whether this version ends the session instead of describing it
 * @param startAt the first millisecond of the session, which is part of its key
 * @param endAt the end of the session
 * @param writtenAt the time the version was written
 * @param connectedRanges the connected ranges of the session
 * @param activeRanges the active ranges of the session
 * @param activeMs the active milliseconds stored with the version
 * @param closeReason why the session ended
 * @param leftCensored whether the session began without its join
 * @param estimated whether the end was inferred rather than observed
 * @param incomplete whether the session may still change
 * @param context the attributes the stream declares
 * @param retentionDays the retention the version was written under
 */
public record SessionRow(UUID projectId, String actorKind, String actorId, String streamId, Scope scope, String partitionKey,
	long publishRevision, boolean superseded, long startAt, long endAt, long writtenAt, List<Range> connectedRanges,
	List<Range> activeRanges, long activeMs, CloseReason closeReason, boolean leftCensored, boolean estimated,
	boolean incomplete, Map<String, String> context, int retentionDays) {

	/**
	 * Identifies one session of an actor. Two versions with the same key are two versions of the same session.
	 *
	 * @param scope the scope the session counts at
	 * @param partitionKey the partition, or the empty string at actor scope
	 * @param startAt the first millisecond of the session
	 */
	public record Key(Scope scope, String partitionKey, long startAt) {
	}

	/**
	 * @return the key of this session
	 */
	public Key key() {
		return new Key(scope, partitionKey, startAt);
	}

	/**
	 * Builds the tombstone that ends this session at a new revision. It keeps the data of this version, so the stored
	 * row still describes what was superseded.
	 *
	 * @param revision the revision that supersedes this version
	 * @param writtenAt the time the tombstone is written
	 * @return the tombstone
	 */
	public SessionRow tombstone(long revision, long writtenAt) {
		return new SessionRow(projectId, actorKind, actorId, streamId, scope, partitionKey, revision, true, startAt, endAt,
			writtenAt, connectedRanges, activeRanges, activeMs, closeReason, leftCensored, estimated, incomplete,
			context, retentionDays);
	}
}
