package cc.fascinated.prism.analytics.actor.service.session.replay;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.PartitionSegment;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent.Role;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.common.time.TimeRanges;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The lifecycle state of one partition on one stream. A join opens a connection and a quit closes it into a pending
 * session that a reconnect within its grace still continues. Evidence keeps a connection open, and only a join or the
 * watermark after the idle timeout closes it, at its last event. On a stream that moves partitions several reporters
 * share one track, so an open connection belongs to the reporter of its last join and ignores the others' events. A
 * reporter whose connection a join displaced stays live until it quits or is silent for the idle timeout; its next
 * evidence after the owner quits continues the quit session from the quit, on that reporter's partition. A grace or an
 * activity window outside its allowed bounds counts as not sent.
 */
final class LifecycleTrack {

	/** The partition of a stretch whose events never named one; a stream that moves partitions can open with none. */
	private static final String UNKNOWN_PARTITION = "";

	private final ActorRules.Stream stream;
	private final String partitionKey;
	private final List<Session> finalized = new ArrayList<>();
	private final Map<String, Displaced> displaced = new HashMap<>();
	private Session open;
	private Session pending;
	private boolean awaitingJoin;
	private long orphanQuits;
	private long orphanEvidence;

	/**
	 * Creates the state for one partition.
	 *
	 * @param stream the stream whose keys and grace the events use
	 * @param partitionKey the partition, or the empty string for unpartitioned kinds
	 */
	LifecycleTrack(ActorRules.Stream stream, String partitionKey) {
		this.stream = stream;
		this.partitionKey = partitionKey;
	}

	/**
	 * @return a track in the same state that can go on independently of this one
	 */
	LifecycleTrack copy() {
		LifecycleTrack copy = new LifecycleTrack(stream, partitionKey);
		copy.finalized.addAll(finalized);
		copy.displaced.putAll(displaced);
		copy.open = open == null ? null : new Session(open);
		copy.pending = pending == null ? null : new Session(pending);
		copy.awaitingJoin = awaitingJoin;
		copy.orphanQuits = orphanQuits;
		copy.orphanEvidence = orphanEvidence;
		return copy;
	}

	/**
	 * Finds when this track changes by itself: a silent connection goes idle, and a quit session closes for good.
	 *
	 * @param watermark the watermark the track was last closed at
	 * @return the first watermark above it at which the sessions differ, or {@link Long#MAX_VALUE}
	 */
	long nextDeadline(long watermark) {
		if (open != null) {
			if (open.lastEventAt >= watermark) {
				return watermark + 1;
			}
			return open.lastEventAt + SessionReplay.IDLE_TIMEOUT_MILLIS;
		}
		if (pending != null && watermark < pending.quitAt + pending.graceMillis) {
			return pending.quitAt + pending.graceMillis;
		}
		return Long.MAX_VALUE;
	}

	/**
	 * Finds the start of what later events can still change.
	 *
	 * @param at the time every earlier event was applied by
	 * @return the start of the open session, or of a quit session that can still continue, or {@link Long#MAX_VALUE}
	 */
	long unsettledFrom(long at) {
		if (open != null) {
			return open.startAt;
		}
		boolean canContinue = pending != null && (at <= pending.quitAt + pending.graceMillis
			|| displaced.values().stream().anyMatch((connection) -> connection.isLive(at)));
		return canContinue ? pending.startAt : Long.MAX_VALUE;
	}

	/**
	 * Lists the bounds of the closed sessions, including a quit session.
	 *
	 * @param bounds receives the start and end of each session
	 */
	void collectClosed(List<Range> bounds) {
		finalized.forEach((session) -> bounds.add(new Range(session.startAt, session.endAt)));
		if (pending != null) {
			bounds.add(new Range(pending.startAt, pending.endAt));
		}
	}

	/**
	 * Takes out the closed sessions that ended before a time. A quit session taken this way must be settled; the track
	 * then goes on ignoring evidence until the next join, as it would with the session in place.
	 *
	 * @param before the exclusive end of what is taken
	 * @param taken receives the sessions
	 */
	void takeClosed(long before, List<SessionInterval> taken) {
		finalized.removeIf((session) -> {
			if (session.endAt >= before) {
				return false;
			}
			taken.add(toInterval(session));
			return true;
		});
		if (pending != null && pending.endAt < before) {
			pending.closeReason = CloseReason.QUIT;
			taken.add(toInterval(pending));
			pending = null;
			awaitingJoin = true;
		}
	}

	/**
	 * @return quits that arrived with no connection open; they are ignored
	 */
	long orphanQuits() {
		return orphanQuits;
	}

	/**
	 * @return evidence that arrived with no connection open, whether or not it started censored coverage
	 */
	long orphanEvidence() {
		return orphanEvidence;
	}

	/**
	 * Applies one event of this partition, in replay order.
	 *
	 * @param event the event
	 */
	void apply(ReplayEvent event) {
		if (event.role() == Role.JOIN) {
			join(event);
		} else if (fromAnotherReporter(event)) {
			trackDisplaced(event);
		} else if (event.role() == Role.QUIT) {
			displaced.remove(event.partitionKey());
			quit(event);
		} else {
			if (open == null) {
				resumeDisplaced(event);
			}
			evidence(event);
		}
	}

	/**
	 * Closes what is still running at the watermark and returns every session of this partition.
	 *
	 * @param watermark the exclusive receipt watermark the replay runs to
	 * @return the sessions of this partition, in the order they were finalized
	 */
	List<SessionInterval> finish(long watermark) {
		if (open != null) {
			boolean idle = watermark - open.lastEventAt >= SessionReplay.IDLE_TIMEOUT_MILLIS;
			closeOpen(idle ? open.lastEventAt : watermark, idle ? CloseReason.IDLE : CloseReason.OPEN);
		}
		if (pending != null) {
			pending.closeReason = watermark < pending.quitAt + pending.graceMillis ? CloseReason.PENDING : CloseReason.QUIT;
			finalized.add(pending);
			pending = null;
		}
		return finalized.stream().map(this::toInterval).toList();
	}

	private boolean fromAnotherReporter(ReplayEvent event) {
		return stream.movesPartition() && open != null && !open.reporter.equals(event.partitionKey());
	}

	private void trackDisplaced(ReplayEvent event) {
		Displaced connection = displaced.remove(event.partitionKey());
		if (connection == null || event.role() == Role.QUIT || !connection.isLive(event.at())) {
			return;
		}
		String destination = event.role() == Role.MOVE ? event.partitionTo() : null;
		displaced.put(event.partitionKey(), new Displaced(event.at(), connection.graceMillis,
			destination == null ? connection.partition : destination));
	}

	/**
	 * Reopens the quit session for a displaced reporter that is still live. It was connected all along, so the session
	 * continues from the quit whatever the grace.
	 */
	private void resumeDisplaced(ReplayEvent event) {
		Displaced connection = displaced.remove(event.partitionKey());
		if (connection == null || !connection.isLive(event.at())) {
			return;
		}
		open = pending;
		pending = null;
		open.reporter = event.partitionKey();
		open.graceMillis = connection.graceMillis;
		open.segmentStart = open.quitAt;
		openPartitionSegment(open, open.quitAt, connection.partition);
	}

	private void join(ReplayEvent event) {
		long grace = graceMillis(event);
		if (open != null) {
			long silence = event.at() - open.lastEventAt;
			boolean idle = silence >= SessionReplay.IDLE_TIMEOUT_MILLIS;
			if (stream.movesPartition() && !idle) {
				displaced.put(open.reporter, new Displaced(open.lastEventAt, open.graceMillis, open.segmentPartition));
			}
			closeOpen(open.lastEventAt, idle ? CloseReason.IDLE : CloseReason.NEXT_JOIN);
		}
		displaced.remove(event.partitionKey());
		awaitingJoin = false;
		Session session;
		if (pending != null && event.at() - pending.quitAt <= pending.graceMillis) {
			session = pending;
			pending = null;
		} else {
			if (pending != null) {
				pending.closeReason = CloseReason.QUIT;
				finalized.add(pending);
				pending = null;
			}
			session = new Session(event.at(), false);
		}
		session.reporter = event.partitionKey();
		session.graceMillis = grace;
		session.segmentStart = event.at();
		session.lastEventAt = event.at();
		String partition = event.partitionTo();
		openPartitionSegment(session, event.at(), partition);
		open = session;
	}

	private void quit(ReplayEvent event) {
		if (open == null) {
			orphanQuits++;
			return;
		}
		Session session = open;
		open = null;
		session.connectedRanges.add(new Range(session.segmentStart, event.at()));
		session.quitAt = event.at();
		session.endAt = event.at();
		closePartitionSegment(session, event.at());
		recordActivity(event, session);
		pending = session;
	}

	private void evidence(ReplayEvent event) {
		if (open == null) {
			orphanEvidence++;
			if (pending != null || awaitingJoin) {
				return;
			}
			open = new Session(event.at(), true);
			open.reporter = event.partitionKey();
			open.graceMillis = defaultGraceMillis();
			open.segmentStart = event.at();
			open.lastEventAt = event.at();
			openPartitionSegment(open, event.at(), null);
		}
		open.lastEventAt = event.at();
		if (event.role() == Role.MOVE) {
			closePartitionSegment(open, event.at());
			openPartitionSegment(open, event.at(), event.partitionTo());
		}
		if (event.role() == Role.HEARTBEAT) {
			recordActivity(event, open);
		}
	}

	private void closeOpen(long endAt, CloseReason reason) {
		open.connectedRanges.add(new Range(open.segmentStart, endAt));
		closePartitionSegment(open, endAt);
		open.endAt = endAt;
		open.closeReason = reason;
		finalized.add(open);
		open = null;
	}

	/**
	 * Starts the stretch of a session on a partition. A session that opens with no known partition is recorded on
	 * {@link #UNKNOWN_PARTITION}, and so is a move that names no destination.
	 */
	private void openPartitionSegment(Session session, long at, String partition) {
		if (!stream.movesPartition()) {
			return;
		}
		session.segmentPartition = partition == null ? UNKNOWN_PARTITION : partition;
		session.partitionSegmentStart = at;
	}

	private void closePartitionSegment(Session session, long at) {
		if (!stream.movesPartition()) {
			return;
		}
		session.partitionSegments.add(new PartitionSegment(session.segmentPartition, session.partitionSegmentStart, at));
	}

	private void recordActivity(ReplayEvent event, Session session) {
		ActorRules.ActivityWindow window = stream.keys().activity();
		if (window == null) {
			return;
		}
		Long windowMillis = event.windowMillis();
		Long activeMillis = event.activeMillis();
		if (windowMillis == null || activeMillis == null || windowMillis > window.maxWindowMillis() || activeMillis < 0
			|| activeMillis > windowMillis) {
			return;
		}
		long windowStart = event.at() - windowMillis;
		session.activeRanges.add(new Range(windowStart, windowStart + activeMillis));
	}

	private long graceMillis(ReplayEvent event) {
		Long grace = event.graceMillis();
		return grace == null || grace < 0 || grace > stream.keys().maxGraceMillis() ? defaultGraceMillis() : grace;
	}

	private long defaultGraceMillis() {
		return stream.graceSeconds() * 1000L;
	}

	private SessionInterval toInterval(Session session) {
		List<Range> connected = TimeRanges.normalize(session.connectedRanges);
		return new SessionInterval(stream.id(), Scope.PARTITION, partitionKey, session.startAt, session.endAt, connected,
			TimeRanges.intersect(session.activeRanges, connected), session.closeReason, session.leftCensored,
			session.graceMillis, Map.of(), session.partitionSegments);
	}

	/**
	 * A connection that another reporter's join took the track from and that has not quit.
	 *
	 * @param seenAt the time of the reporter's last event
	 * @param graceMillis the reconnect grace of its join
	 * @param partition the partition it was last on
	 */
	private record Displaced(long seenAt, long graceMillis, String partition) {

		private boolean isLive(long at) {
			return at - seenAt < SessionReplay.IDLE_TIMEOUT_MILLIS;
		}
	}

	/**
	 * One session under construction. Connected time is stored as closed segments; a merged reconnect appends a segment to
	 * the same session.
	 */
	private static final class Session {

		private final long startAt;
		private final boolean leftCensored;
		private final List<Range> connectedRanges = new ArrayList<>();
		private final List<Range> activeRanges = new ArrayList<>();
		private final List<PartitionSegment> partitionSegments = new ArrayList<>();
		private String reporter;
		private String segmentPartition;
		private long partitionSegmentStart;
		private long segmentStart;
		private long lastEventAt;
		private long quitAt;
		private long endAt;
		private long graceMillis;
		private CloseReason closeReason;

		private Session(long startAt, boolean leftCensored) {
			this.startAt = startAt;
			this.leftCensored = leftCensored;
		}

		private Session(Session source) {
			this(source.startAt, source.leftCensored);
			connectedRanges.addAll(source.connectedRanges);
			activeRanges.addAll(source.activeRanges);
			partitionSegments.addAll(source.partitionSegments);
			reporter = source.reporter;
			segmentPartition = source.segmentPartition;
			partitionSegmentStart = source.partitionSegmentStart;
			segmentStart = source.segmentStart;
			lastEventAt = source.lastEventAt;
			quitAt = source.quitAt;
			endAt = source.endAt;
			graceMillis = source.graceMillis;
			closeReason = source.closeReason;
		}
	}
}
