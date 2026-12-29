package cc.fascinated.prism.analytics.actor.service.session.replay;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Splits one actor's evidence into visits at gaps of at least the inactivity timeout. A visit spans its first to its last
 * evidence; it never gains time from the silence after it, so a single event is a visit of zero length.
 */
final class InactivityTrack {

	private final long gapMillis;
	private final List<Visit> finalized = new ArrayList<>();
	private Visit current;

	InactivityTrack(long gapMillis) {
		this.gapMillis = gapMillis;
	}

	/**
	 * Records one qualifying evidence event, in replay order.
	 *
	 * @param at the event time in epoch milliseconds
	 */
	void onEvidence(long at) {
		if (current != null && at - current.lastEventAt >= gapMillis) {
			close(CloseReason.GAP);
		}
		if (current == null) {
			current = new Visit(at);
		}
		current.lastEventAt = at;
	}

	/**
	 * @return a track in the same state that can go on independently of this one
	 */
	InactivityTrack copy() {
		InactivityTrack copy = new InactivityTrack(gapMillis);
		copy.finalized.addAll(finalized);
		if (current != null) {
			copy.current = new Visit(current.startAt);
			copy.current.lastEventAt = current.lastEventAt;
		}
		return copy;
	}

	/**
	 * @return the time at which the running visit is over without another event, or {@link Long#MAX_VALUE}
	 */
	long nextDeadline() {
		return current == null ? Long.MAX_VALUE : current.lastEventAt + gapMillis;
	}

	/**
	 * Closes the running visit when no later event can continue it, and finds the start of what still can change.
	 *
	 * @param at the time every earlier event was applied by
	 * @return the start of the visit still running, or {@link Long#MAX_VALUE}
	 */
	long unsettledFrom(long at) {
		if (current != null && at - current.lastEventAt >= gapMillis) {
			close(CloseReason.GAP);
		}
		return current == null ? Long.MAX_VALUE : current.startAt;
	}

	/**
	 * Lists the bounds of the closed visits.
	 *
	 * @param bounds receives the start and end of each visit
	 */
	void collectClosed(List<Range> bounds) {
		finalized.forEach((visit) -> bounds.add(new Range(visit.startAt, visit.lastEventAt)));
	}

	/**
	 * Takes out the closed visits that ended before a time.
	 *
	 * @param before the exclusive end of what is taken
	 * @param taken receives the visits
	 */
	void takeClosed(long before, List<SessionInterval> taken) {
		finalized.removeIf((visit) -> {
			if (visit.lastEventAt >= before) {
				return false;
			}
			taken.add(toInterval(visit));
			return true;
		});
	}

	/**
	 * Closes the visit still running at the watermark and returns every visit.
	 *
	 * @param watermark the exclusive receipt watermark the replay runs to
	 * @return the visits in order
	 */
	List<SessionInterval> finish(long watermark) {
		if (current != null) {
			close(watermark - current.lastEventAt >= gapMillis ? CloseReason.GAP : CloseReason.OPEN);
		}
		return finalized.stream().map(InactivityTrack::toInterval).toList();
	}

	private void close(CloseReason reason) {
		current.closeReason = reason;
		finalized.add(current);
		current = null;
	}

	private static SessionInterval toInterval(Visit visit) {
		return new SessionInterval(null, Scope.ACTOR, "", visit.startAt, visit.lastEventAt, List.of(), List.of(),
			visit.closeReason, false, 0L, Map.of(), List.of());
	}

	/**
	 * One visit under construction.
	 */
	private static final class Visit {

		private final long startAt;
		private long lastEventAt;
		private CloseReason closeReason;

		private Visit(long startAt) {
			this.startAt = startAt;
			this.lastEventAt = startAt;
		}
	}
}
