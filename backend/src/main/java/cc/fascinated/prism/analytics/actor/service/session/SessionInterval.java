package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.common.time.TimeRanges;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One session of one actor at one scope. The end is the last evidence seen, never the time of the run; only an open
 * session ends at the watermark, because nothing later is known.
 *
 * @param streamId the lifecycle stream the session came from, or {@code null} for inactivity kinds
 * @param scope whether the session counts for the whole actor or for one partition of it
 * @param partitionKey the partition, or the empty string at actor scope
 * @param startAt the first millisecond of the session
 * @param endAt the end of the session, at or after {@code startAt}
 * @param connectedRanges the ranges the actor was connected, disjoint and ordered; empty for inactivity visits
 * @param activeRanges the active ranges, clipped to the connected ranges
 * @param closeReason why the session ended
 * @param leftCensored whether the session began without its join, so coverage before it is unknown
 * @param graceMillis the reconnect grace frozen at the session's last join, or 0 when the kind has none
 * @param attributes the partition and move data the stream declares, under generic names
 * @param partitionSegments for a stream that moves partitions, the stretches of the session on each partition, in
 *                          order; empty otherwise
 */
public record SessionInterval(String streamId, Scope scope, String partitionKey, long startAt, long endAt,
	List<Range> connectedRanges, List<Range> activeRanges, CloseReason closeReason, boolean leftCensored,
	long graceMillis, Map<String, String> attributes, List<PartitionSegment> partitionSegments) {

	/**
	 * One stretch of a session on one partition. The first stretch starts at the join, each move closes one stretch
	 * and opens the next at the move time, and the last stretch ends at the session end. A stretch can be empty when a
	 * move and the quit share a millisecond.
	 *
	 * @param partitionKey the partition the stretch belongs to
	 * @param startAt the first millisecond of the stretch
	 * @param endAt the end of the stretch, at or after {@code startAt}
	 */
	public record PartitionSegment(String partitionKey, long startAt, long endAt) {

		public PartitionSegment {
			if (endAt < startAt) {
				throw new IllegalArgumentException("segment end " + endAt + " is before its start " + startAt);
			}
		}
	}

	public enum Scope {
		ACTOR,
		PARTITION;

		/**
		 * @return the value stored in {@code actor_sessions.scope}
		 */
		public String wireValue() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * Why a session ended. {@link #PENDING} means a reconnect within grace is still possible; {@link #OPEN} means the
	 * session was still running at the watermark.
	 */
	public enum CloseReason {
		QUIT,
		NEXT_JOIN,
		IDLE,
		GAP,
		PENDING,
		OPEN;

		/**
		 * @return the value stored in {@code actor_sessions.close_reason}
		 */
		public String wireValue() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * Keeps one session per scope, partition and start, which is what publication requires. Events sharing a
	 * millisecond, such as a join with no later event beside another source's join or a repeated one, can replay as
	 * several. The one with the most connected time wins, then the later end, then the earlier in the list.
	 *
	 * @param sessions the sessions, the more authoritative first where two can tie
	 * @return the sessions with distinct keys, ordered by start and then partition
	 */
	public static List<SessionInterval> longestPerKey(List<SessionInterval> sessions) {
		Comparator<SessionInterval> length = Comparator
			.<SessionInterval>comparingLong((session) -> TimeRanges.totalLength(session.connectedRanges()))
			.thenComparingLong(SessionInterval::endAt);
		Map<List<Object>, SessionInterval> byKey = new LinkedHashMap<>();
		for (SessionInterval session : sessions) {
			byKey.merge(List.of(session.scope(), session.partitionKey(), session.startAt()), session,
				(kept, candidate) -> length.compare(candidate, kept) > 0 ? candidate : kept);
		}
		return byKey.values().stream()
			.sorted(Comparator.comparingLong(SessionInterval::startAt).thenComparing(SessionInterval::partitionKey))
			.toList();
	}

	public SessionInterval {
		if (endAt < startAt) {
			throw new IllegalArgumentException("session end " + endAt + " is before its start " + startAt);
		}
		if (scope == Scope.ACTOR && !partitionKey.isEmpty()) {
			throw new IllegalArgumentException("actor scope takes no partition key");
		}
		connectedRanges = List.copyOf(connectedRanges);
		activeRanges = List.copyOf(activeRanges);
		attributes = Map.copyOf(attributes);
		partitionSegments = List.copyOf(partitionSegments);
	}

	/**
	 * @return the milliseconds the actor was active, never more than the connected time of the session
	 */
	public long activeMs() {
		return TimeRanges.totalLength(activeRanges);
	}

	/**
	 * @return whether the end was inferred rather than observed as a quit
	 */
	public boolean isEstimated() {
		return closeReason == CloseReason.NEXT_JOIN || closeReason == CloseReason.IDLE
			|| closeReason == CloseReason.GAP || closeReason == CloseReason.OPEN;
	}

	/**
	 * @return whether the session may still change, because it is open or a reconnect can still extend it
	 */
	public boolean isIncomplete() {
		return closeReason == CloseReason.OPEN || closeReason == CloseReason.PENDING;
	}
}
