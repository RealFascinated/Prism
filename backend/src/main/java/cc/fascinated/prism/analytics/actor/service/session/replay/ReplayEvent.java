package cc.fascinated.prism.analytics.actor.service.session.replay;

import java.util.Comparator;

/**
 * One event of one actor on one stream, reduced to what the replay needs. Equal timestamps are ordered by role, then
 * receipt, then the values the replay reads, so every run replays the same order however the events were fetched.
 *
 * @param at event time in epoch milliseconds
 * @param receivedAt receipt time in epoch milliseconds, used only to break ties
 * @param group the ingest group that stored the event, which means nothing to the replay
 * @param role what the event means to its stream
 * @param partitionKey the partition the event belongs to, or the empty string for unpartitioned kinds
 * @param partitionTo the partition the event names as its destination, or {@code null}
 * @param graceMillis the reconnect grace the event sets, or {@code null}
 * @param activeMillis the active time inside the reported window, or {@code null}
 * @param windowMillis the length of the reported activity window, or {@code null}
 */
public record ReplayEvent(long at, long receivedAt, long group, Role role, String partitionKey, String partitionTo,
	Long graceMillis, Long activeMillis, Long windowMillis) {

	/**
	 * Replay order: time, then role, then receipt, then the values the replay reads. The declared order of {@link Role}
	 * puts a quit before a join at the same millisecond, so the quit closes the earlier connection first.
	 */
	public static final Comparator<ReplayEvent> ORDER = Comparator
		.comparingLong(ReplayEvent::at)
		.thenComparing(ReplayEvent::role)
		.thenComparingLong(ReplayEvent::receivedAt)
		.thenComparing(ReplayEvent::partitionKey)
		.thenComparing(ReplayEvent::partitionTo, Comparator.nullsFirst(Comparator.naturalOrder()))
		.thenComparing(ReplayEvent::graceMillis, Comparator.nullsFirst(Comparator.naturalOrder()))
		.thenComparing(ReplayEvent::activeMillis, Comparator.nullsFirst(Comparator.naturalOrder()))
		.thenComparing(ReplayEvent::windowMillis, Comparator.nullsFirst(Comparator.naturalOrder()));

	/**
	 * What an event means to its stream. The declaration order is the tie-break order at equal timestamps.
	 */
	public enum Role {
		QUIT,
		JOIN,
		MOVE,
		HEARTBEAT,
		EVIDENCE
	}
}
