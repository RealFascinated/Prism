package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.List;

/**
 * One session as the engine stores it. A connection that is still running ends at {@link #RUNNING} instead of at the
 * watermark, so the stored form of a player who stays online does not change with time.
 *
 * @param key what the session is identified by
 * @param live whether later events or time alone can still change it
 * @param streamId the stream it came from, empty for a kind without streams
 * @param endedAt its end in epoch milliseconds, or {@link #RUNNING}
 * @param connected the connected ranges, disjoint and ordered
 * @param active the active ranges, inside the connected ones
 * @param closeReason why it ended
 * @param leftCensored whether it began without its join
 * @param estimated whether its end was inferred
 */
public record TrackedSession(Key key, boolean live, String streamId, long endedAt, List<Range> connected, List<Range> active,
	CloseReason closeReason, boolean leftCensored, boolean estimated) {

	/** The end of a range that is still running: 2100-01-01, in epoch milliseconds. */
	public static final long RUNNING = 4_102_444_800_000L;

	private static final long SESSION_BYTES = 160;
	private static final long RANGE_BYTES = 32;

	/**
	 * What identifies a session of one actor.
	 *
	 * @param place     the whole actor, or the partition the session counts for
	 * @param startedAt its start in epoch milliseconds
	 */
	public record Key(PlaceKey place, long startedAt) {
	}

	/**
	 * Turns a replayed session into its stored form.
	 *
	 * @param session the session, closed at the watermark
	 * @param watermark the watermark it was closed at
	 * @return the stored form
	 */
	public static TrackedSession of(SessionInterval session, long watermark) {
		List<Range> connected = session.connectedRanges();
		long endedAt = session.endAt();
		if (session.streamId() == null) {
			connected = endedAt > session.startAt() ? List.of(new Range(session.startAt(), endedAt))
				: List.of(); // a visit has no connection and counts as connected from its first to its last event
		} else if (session.closeReason() == CloseReason.OPEN && endedAt == watermark && !connected.isEmpty()
			&& connected.getLast().end() == watermark) {
			connected = new ArrayList<>(connected);
			connected.set(connected.size() - 1, new Range(connected.getLast().start(), RUNNING));
			connected = List.copyOf(connected);
			endedAt = RUNNING;
		}
		return new TrackedSession(new Key(placeOf(session), session.startAt()),
			session.isIncomplete(), session.streamId() == null ? "" : session.streamId(), endedAt, connected,
			session.activeRanges(), session.closeReason(), session.leftCensored(), session.isEstimated());
	}

	/**
	 * @return about how much memory the session takes
	 */
	public long bytes() {
		return SESSION_BYTES + RANGE_BYTES * (connected.size() + active.size());
	}

	private static PlaceKey placeOf(SessionInterval session) {
		return session.scope() == Scope.ACTOR ? PlaceKey.WHOLE_ACTOR
			: new PlaceKey(PlaceKey.PARTITION, session.partitionKey(), "");
	}
}
