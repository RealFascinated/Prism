package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.PlaceKey;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay.BlindStart;
import java.util.List;
import java.util.function.Predicate;

/**
 * Chooses the event time an actor is loaded from, so that everything before it stands as stored. A start is only right
 * when no state of a full replay reaches across it, which {@link #isSettled} proves from the events themselves: a long
 * enough silence before the start, and every stream resuming with a join. A start that fails is moved back and tried
 * again; the retention floor is always right, because it is a full replay.
 */
final class ReplayStart {

	/**
	 * Picks the first start to try: the earliest change, moved back over every stored session that can still change or that
	 * the change touches.
	 *
	 * @param plan the kind's plan
	 * @param stored the actor's stored sessions, ordered by start
	 * @param changedFrom the earliest event time not published yet, in epoch milliseconds
	 * @param floor the oldest retained event time, in epoch milliseconds
	 * @return the start in epoch milliseconds, never before the floor
	 */
	static long of(KindPlan plan, List<TrackedSession> stored, long changedFrom, long floor) {
		long start = changedFrom;
		for (TrackedSession session : stored) {
			if (session.live()) {
				start = Math.min(start, session.key().startedAt());
			}
		}
		return moveBack(plan, stored, start, floor);
	}

	/**
	 * Tells whether a replay that began at a start gives the same sessions from there on as a full replay.
	 *
	 * @param plan the kind's plan
	 * @param stored the actor's stored sessions
	 * @param quietBefore whether the actor had no event right before the start
	 * @param blindStarts the streams that did not resume with a join
	 * @param start the start the replay began at, in epoch milliseconds
	 * @param floor the oldest retained event time, in epoch milliseconds
	 * @return {@code true} when the replay can be used
	 */
	static boolean isSettled(KindPlan plan, List<TrackedSession> stored, boolean quietBefore,
		List<BlindStart> blindStarts, long start, long floor) {
		return start <= floor || (quietBefore && blindStarts.stream()
			.allMatch((blindStart) -> isFirstOfTrack(plan, stored, blindStart)));
	}

	/**
	 * Moves an unsettled start back to the last stored session of each stream that resumed without a join, and to the last
	 * stored session when there was no silence before the start. The floor is used when no such session is stored.
	 *
	 * @param plan the kind's plan
	 * @param stored the actor's stored sessions, ordered by start
	 * @param quietBefore whether the actor had no event right before the start
	 * @param blindStarts the streams that did not resume with a join
	 * @param start the start the replay began at, in epoch milliseconds
	 * @param floor the oldest retained event time, in epoch milliseconds
	 * @return an earlier start, never before the floor
	 */
	static long widen(KindPlan plan, List<TrackedSession> stored, boolean quietBefore, List<BlindStart> blindStarts,
		long start, long floor) {
		long widened = quietBefore ? start : lastStartBefore(stored, start, floor, (session) -> true);
		for (BlindStart blindStart : blindStarts) {
			if (!isFirstOfTrack(plan, stored, blindStart)) {
				widened = Math.min(widened,
					lastStartBefore(stored, start, floor, (session) -> isOfTrack(plan, session, blindStart)));
			}
		}
		return moveBack(plan, stored, widened, floor);
	}

	/**
	 * A stream's first event ever can be evidence without a join. Nothing can come before it when no earlier session of
	 * the stream is stored, unless an earlier event arrives late, which moves the start itself.
	 */
	private static boolean isFirstOfTrack(KindPlan plan, List<TrackedSession> stored, BlindStart blindStart) {
		boolean any = false;
		for (TrackedSession session : stored) {
			if (isOfTrack(plan, session, blindStart) && session.key().startedAt() <= blindStart.at()) {
				if (plan.storesEveryTrack() && session.leftCensored() && session.streamId().equals(blindStart.streamId())
					&& session.key().startedAt() == blindStart.at()) {
					return true;
				}
				any = true;
			}
		}
		return !any;
	}

	/**
	 * The stored sessions of a stream may be told under another stream's name, once sessions of both were put together,
	 * so every session at the same place counts. A kind that stores only what was put together does not tell the places
	 * apart, so every session of the actor counts.
	 */
	private static boolean isOfTrack(KindPlan plan, TrackedSession session, BlindStart blindStart) {
		return !plan.storesEveryTrack() || blindStart.partitionKey().isEmpty() ? session.key().place().scope() == PlaceKey.ACTOR
			: session.key().place().partitionKey().equals(blindStart.partitionKey());
	}

	private static long lastStartBefore(List<TrackedSession> stored, long start, long floor,
		Predicate<TrackedSession> filter) {
		return stored.stream().filter((session) -> session.key().startedAt() < start && filter.test(session))
			.mapToLong((session) -> session.key().startedAt()).max().orElse(floor);
	}

	/**
	 * Moves a start back over every stored session that reaches into its lookback. The sessions are walked newest first, so
	 * one pass follows the whole chain.
	 */
	private static long moveBack(KindPlan plan, List<TrackedSession> stored, long start, long floor) {
		long lookback = plan.lookbackMillis();
		long moved = start;
		for (TrackedSession session : stored.reversed()) {
			if (session.key().startedAt() < moved && session.endedAt() >= moved - lookback) {
				moved = session.key().startedAt();
			}
		}
		return Math.max(moved, floor);
	}
}
