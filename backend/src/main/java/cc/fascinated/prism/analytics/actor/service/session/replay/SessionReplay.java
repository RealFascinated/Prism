package cc.fascinated.prism.analytics.actor.service.session.replay;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Replays one actor's events on one stream into sessions. Lifecycle kinds run one state machine per partition; inactivity
 * kinds split their evidence into visits at gaps. The replay is incremental: {@link #feed} takes events in
 * {@link ReplayEvent#ORDER} in any number of pages, and {@link #finish} closes the state at the watermark. Every name,
 * key and bound comes from the rules and stream, so the core stays generic.
 */
public final class SessionReplay {

	/**
	 * The silence after which a join or the watermark closes a lifecycle session as idle, at its last event. Five missed
	 * 30-second heartbeats.
	 */
	public static final long IDLE_TIMEOUT_MILLIS = 150_000L;

	private static final Comparator<SessionInterval> SESSION_ORDER = Comparator.comparingLong(SessionInterval::startAt)
		.thenComparing(SessionInterval::partitionKey);

	private final ActorRules rules;
	private final ActorRules.Stream stream;
	private final Map<String, LifecycleTrack> lifecycleTracks = new TreeMap<>();
	private final InactivityTrack inactivityTrack;
	private final List<BlindStart> blindStarts = new ArrayList<>();
	private ReplayEvent previous;
	private long ambiguousTies;
	private boolean finished;

	/**
	 * Creates a replay for one actor on one stream.
	 *
	 * @param rules the kind's rules
	 * @param stream the lifecycle stream, required for {@link Mode#LIFECYCLE} and {@code null} otherwise
	 */
	public SessionReplay(ActorRules rules, ActorRules.Stream stream) {
		this(rules, stream, newInactivityTrack(rules));
	}

	private SessionReplay(ActorRules rules, ActorRules.Stream stream, InactivityTrack inactivityTrack) {
		this.rules = rules;
		this.stream = stream;
		this.inactivityTrack = inactivityTrack;
		if ((rules.mode() == Mode.LIFECYCLE) != (stream != null)) {
			throw new IllegalArgumentException("a lifecycle kind replays one stream, and no other kind takes one");
		}
	}

	private static InactivityTrack newInactivityTrack(ActorRules rules) {
		if (rules.mode() != Mode.INACTIVITY) {
			return null;
		}
		if (rules.inactivitySeconds() == null) {
			throw new IllegalArgumentException("an inactivity kind needs its gap in seconds");
		}
		return new InactivityTrack(rules.inactivitySeconds() * 1000L);
	}

	/**
	 * Feeds the next events of the actor. Events must follow {@link ReplayEvent#ORDER} across every page fed, and no
	 * event may be later than the watermark passed to {@link #finish}.
	 *
	 * @param page the events, in replay order
	 * @throws IllegalArgumentException when an event is out of order
	 */
	public void feed(List<ReplayEvent> page) {
		requireNotFinished();
		for (ReplayEvent event : page) {
			if (previous != null) {
				if (ReplayEvent.ORDER.compare(previous, event) > 0) {
					throw new IllegalArgumentException("events must be fed in replay order");
				}
				if (previous.at() == event.at() && previous.role() == event.role()) {
					ambiguousTies++;
				}
			}
			previous = event;
			apply(event);
		}
	}

	/**
	 * @return a replay in the same state that can go on independently of this one
	 */
	public SessionReplay copy() {
		SessionReplay copy = new SessionReplay(rules, stream, inactivityTrack == null ? null : inactivityTrack.copy());
		lifecycleTracks.forEach((partition, track) -> copy.lifecycleTracks.put(partition, track.copy()));
		copy.blindStarts.addAll(blindStarts);
		copy.previous = previous;
		copy.ambiguousTies = ambiguousTies;
		return copy;
	}

	/**
	 * Finds when the sessions change without another event, because a silent connection goes idle or a quit becomes final.
	 *
	 * @param watermark the watermark the sessions were last closed at
	 * @return the first watermark above it with other sessions, or {@link Long#MAX_VALUE}
	 */
	public long nextDeadline(long watermark) {
		long deadline = inactivityTrack == null ? Long.MAX_VALUE : inactivityTrack.nextDeadline();
		for (LifecycleTrack track : lifecycleTracks.values()) {
			deadline = Math.min(deadline, track.nextDeadline(watermark));
		}
		return deadline;
	}

	/**
	 * Finds the start of what events after a time can still change.
	 *
	 * @param at the time every earlier event was fed by
	 * @return the earliest start, or {@link Long#MAX_VALUE} when every session is final
	 */
	public long unsettledFrom(long at) {
		long from = inactivityTrack == null ? Long.MAX_VALUE : inactivityTrack.unsettledFrom(at);
		for (LifecycleTrack track : lifecycleTracks.values()) {
			from = Math.min(from, track.unsettledFrom(at));
		}
		return from;
	}

	/**
	 * Lists the bounds of the sessions that are closed so far.
	 *
	 * @param bounds receives the start and end of each session
	 */
	public void collectClosed(List<Range> bounds) {
		if (inactivityTrack != null) {
			inactivityTrack.collectClosed(bounds);
		}
		lifecycleTracks.values().forEach((track) -> track.collectClosed(bounds));
	}

	/**
	 * Takes out the closed sessions that ended before a time, so the state does not grow with the actor's history. Must
	 * not reach past {@link #unsettledFrom}.
	 *
	 * @param before the exclusive end of what is taken
	 * @return the sessions taken, as a result of this stream
	 */
	public Result takeClosed(long before) {
		List<SessionInterval> taken = new ArrayList<>();
		if (inactivityTrack != null) {
			inactivityTrack.takeClosed(before, taken);
		}
		lifecycleTracks.values().forEach((track) -> track.takeClosed(before, taken));
		taken.sort(SESSION_ORDER);
		return new Result(streamId(), List.copyOf(taken), Counts.NONE, List.of());
	}

	/**
	 * @return the partitions whose first event was not a join
	 */
	public List<BlindStart> blindStarts() {
		return List.copyOf(blindStarts);
	}

	/**
	 * Closes the replay at the watermark. A connection silent for the idle timeout closes at its last event; anything
	 * still running extends only to the watermark.
	 *
	 * @param watermark the exclusive receipt watermark, at or after every event fed
	 * @return the sessions and the counts of what was ambiguous or missing
	 * @throws IllegalArgumentException when an event is later than the watermark
	 */
	public Result finish(long watermark) {
		requireNotFinished();
		finished = true;
		if (previous != null && previous.at() > watermark) {
			throw new IllegalArgumentException("an event is later than the watermark");
		}
		List<SessionInterval> sessions = new ArrayList<>();
		long orphanQuits = 0;
		long orphanEvidence = 0;
		if (rules.mode() == Mode.INACTIVITY) {
			sessions.addAll(inactivityTrack.finish(watermark));
		}
		for (LifecycleTrack track : lifecycleTracks.values()) {
			sessions.addAll(track.finish(watermark));
			orphanQuits += track.orphanQuits();
			orphanEvidence += track.orphanEvidence();
		}
		sessions.sort(SESSION_ORDER);
		long estimatedEnds = sessions.stream().filter(SessionInterval::isEstimated).count();
		long leftCensored = sessions.stream().filter(SessionInterval::leftCensored).count();
		return new Result(streamId(), List.copyOf(sessions),
			new Counts(ambiguousTies, orphanQuits, orphanEvidence, estimatedEnds, leftCensored), List.copyOf(blindStarts));
	}

	private void apply(ReplayEvent event) {
		if (rules.mode() == Mode.INACTIVITY) {
			inactivityTrack.onEvidence(event.at());
		} else if (rules.mode() == Mode.LIFECYCLE) {
			String partition = stream.movesPartition() ? "" : event.partitionKey();
			lifecycleTracks.computeIfAbsent(partition, (key) -> {
				if (event.role() != ReplayEvent.Role.JOIN) {
					blindStarts.add(new BlindStart(stream.id(), key, event.at()));
				}
				return new LifecycleTrack(stream, key);
			}).apply(event);
		}
	}

	private String streamId() {
		return stream == null ? null : stream.id();
	}

	private void requireNotFinished() {
		if (finished) {
			throw new IllegalStateException("the replay is already finished");
		}
	}

	/**
	 * What the replay counted while it ran, so a publication can report ambiguity and coverage loss.
	 *
	 * @param ambiguousTies events that shared a timestamp and role with the event before them
	 * @param orphanQuits quits that arrived with no connection open
	 * @param orphanEvidence evidence that arrived with no connection open
	 * @param estimatedEnds sessions whose end was inferred rather than observed
	 * @param leftCensored sessions that began without their join
	 */
	public record Counts(long ambiguousTies, long orphanQuits, long orphanEvidence, long estimatedEnds,
		long leftCensored) {

		/** The counts of a result that is only part of a run. */
		public static final Counts NONE = new Counts(0, 0, 0, 0, 0);
	}

	/**
	 * The output of one replay.
	 *
	 * @param streamId the stream replayed, or {@code null} for inactivity kinds and kinds with no mode
	 * @param sessions the sessions, ordered by start and then partition
	 * @param counts the counts of the run
	 * @param blindStarts the partitions whose first event was not a join
	 */
	public record Result(String streamId, List<SessionInterval> sessions, Counts counts, List<BlindStart> blindStarts) {
	}

	/**
	 * A partition whose first replayed event was not a join. What that event means depends on whether a connection was
	 * already open, so a replay that did not begin at the actor's first event cannot trust it.
	 *
	 * @param streamId the stream replayed
	 * @param partitionKey the partition, or the empty string for a stream that moves partitions
	 * @param at the time of the first event, in epoch milliseconds
	 */
	public record BlindStart(String streamId, String partitionKey, long at) {
	}
}
