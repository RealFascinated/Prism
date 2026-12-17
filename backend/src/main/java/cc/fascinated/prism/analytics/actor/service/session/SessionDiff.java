package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.service.session.SessionRow.Key;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Compares one actor's replayed sessions with the newest stored version of each session and emits only what the new
 * revision must write: a version for every new or changed session, and a tombstone for every stored session that no
 * longer replays. An unchanged session is never written again, so a rebuild that changes little writes little. Pure
 * computation: reading the stored versions and writing the result belong to the publication.
 */
public final class SessionDiff {

	/**
	 * Where and when the versions of one actor are written.
	 *
	 * @param projectId the project the actor belongs to
	 * @param actorKind the actor kind
	 * @param actorId the actor
	 * @param revision the revision the versions are written at
	 * @param retentionDays the project retention the versions are written under
	 * @param writtenAt the time the versions are written, in epoch milliseconds
	 */
	public record Target(UUID projectId, String actorKind, String actorId, long revision, int retentionDays,
		long writtenAt) {
	}

	/**
	 * Computes the rows the new revision must write for one actor. A stored session that was already superseded is not
	 * tombstoned again, and a session that reappears after a tombstone is written as a new version.
	 *
	 * @param target where and when the versions are written
	 * @param replayed the actor's sessions at every scope, with no two sharing a key
	 * @param newestStored the newest stored version of each session key, tombstones included
	 * @return the rows to write, ordered by start, then partition, then scope
	 * @throws IllegalArgumentException when two replayed sessions share a key, or a stored version is newer than the
	 *                                  target revision
	 */
	public static List<SessionRow> diff(Target target, List<SessionInterval> replayed, List<SessionRow> newestStored) {
		Map<Key, SessionRow> newestByKey = new HashMap<>();
		for (SessionRow stored : newestStored) {
			if (stored.publishRevision() > target.revision()) {
				throw new IllegalArgumentException("stored version at revision " + stored.publishRevision()
					+ " is newer than the target revision " + target.revision());
			}
			newestByKey.merge(stored.key(), stored,
				(current, candidate) -> candidate.publishRevision() > current.publishRevision() ? candidate : current);
		}

		Set<Key> replayedKeys = new HashSet<>();
		List<SessionRow> writes = new ArrayList<>();
		for (SessionInterval interval : replayed) {
			Key key = new Key(interval.scope(), interval.partitionKey(), interval.startAt());
			if (!replayedKeys.add(key)) {
				throw new IllegalArgumentException("two replayed sessions share the key " + key);
			}
			SessionRow stored = newestByKey.get(key);
			if (stored == null || stored.superseded() || !matches(target, stored, interval)) {
				writes.add(version(target, interval));
			}
		}
		for (SessionRow stored : newestByKey.values()) {
			if (!stored.superseded() && !replayedKeys.contains(stored.key())) {
				writes.add(stored.tombstone(target.revision(), target.writtenAt()));
			}
		}

		writes.sort(Comparator.comparingLong(SessionRow::startAt).thenComparing(SessionRow::partitionKey)
			.thenComparingInt((row) -> row.scope().ordinal()));
		return List.copyOf(writes);
	}

	/**
	 * Tells whether a stored version already describes a replayed session. Every column the version holds is compared,
	 * so a change in retention counts as a change too. Ranges and attributes are compared by value.
	 *
	 * @param target the versions being written, which carry the retention
	 * @param stored the newest stored version of the session
	 * @param interval the replayed session
	 * @return {@code true} when writing the session again would store the same data
	 */
	private static boolean matches(Target target, SessionRow stored, SessionInterval interval) {
		return stored.endAt() == interval.endAt()
			&& stored.streamId().equals(streamIdOf(interval))
			&& stored.connectedRanges().equals(interval.connectedRanges())
			&& stored.activeRanges().equals(interval.activeRanges())
			&& stored.closeReason() == interval.closeReason()
			&& stored.leftCensored() == interval.leftCensored()
			&& stored.context().equals(interval.attributes())
			&& stored.retentionDays() == target.retentionDays();
	}

	/**
	 * @return the stream the session came from, or the empty string for an inactivity visit, which has no stream
	 */
	private static String streamIdOf(SessionInterval interval) {
		return interval.streamId() == null ? "" : interval.streamId();
	}

	private static SessionRow version(Target target, SessionInterval interval) {
		return new SessionRow(target.projectId(), target.actorKind(), target.actorId(), streamIdOf(interval),
			interval.scope(), interval.partitionKey(), target.revision(), false, interval.startAt(), interval.endAt(), target.writtenAt(),
			interval.connectedRanges(), interval.activeRanges(), interval.activeMs(), interval.closeReason(),
			interval.leftCensored(), interval.isEstimated(), interval.isIncomplete(), interval.attributes(),
			target.retentionDays());
	}
}
