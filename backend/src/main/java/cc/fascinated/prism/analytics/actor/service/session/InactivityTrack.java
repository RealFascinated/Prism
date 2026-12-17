package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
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

	/**
	 * Creates the visit splitter.
	 *
	 * @param gapMillis the silence that ends a visit
	 */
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
	 * Closes the visit still running at the watermark and returns every visit.
	 *
	 * @param watermark the exclusive receipt watermark the replay runs to
	 * @return the visits in order
	 */
	List<SessionInterval> finish(long watermark) {
		if (current != null) {
			close(watermark - current.lastEventAt >= gapMillis ? CloseReason.IDLE : CloseReason.OPEN);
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
