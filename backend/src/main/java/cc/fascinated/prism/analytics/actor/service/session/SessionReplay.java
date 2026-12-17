package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

	private final ActorRules rules;
	private final ActorRules.Stream stream;
	private final Map<String, LifecycleTrack> lifecycleTracks = new TreeMap<>();
	private final InactivityTrack inactivityTrack;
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
		this.rules = Objects.requireNonNull(rules, "rules");
		this.stream = stream;
		if ((rules.mode() == Mode.LIFECYCLE) != (stream != null)) {
			throw new IllegalArgumentException("a lifecycle kind replays one stream, and no other kind takes one");
		}
		if (rules.mode() == Mode.INACTIVITY) {
			if (rules.inactivitySeconds() == null) {
				throw new IllegalArgumentException("an inactivity kind needs its gap in seconds");
			}
			this.inactivityTrack = new InactivityTrack(rules.inactivitySeconds() * 1000L);
		} else {
			this.inactivityTrack = null;
		}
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
		if (rules.mode() == Mode.NONE) {
			return new Result(null, List.of(), new Counts(0, 0, 0, 0, 0));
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
		sessions.sort(Comparator.comparingLong(SessionInterval::startAt).thenComparing(SessionInterval::partitionKey));
		long estimatedEnds = sessions.stream().filter(SessionInterval::isEstimated).count();
		long leftCensored = sessions.stream().filter(SessionInterval::leftCensored).count();
		return new Result(stream == null ? null : stream.id(), List.copyOf(sessions),
			new Counts(ambiguousTies, orphanQuits, orphanEvidence, estimatedEnds, leftCensored));
	}

	private void apply(ReplayEvent event) {
		if (rules.mode() == Mode.INACTIVITY) {
			inactivityTrack.onEvidence(event.at());
		} else if (rules.mode() == Mode.LIFECYCLE) {
			String partition = stream.movesPartition() ? "" : event.partitionKey();
			lifecycleTracks.computeIfAbsent(partition, (key) -> new LifecycleTrack(stream, key)).apply(event);
		}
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
	}

	/**
	 * The output of one replay.
	 *
	 * @param streamId the stream replayed, or {@code null} for inactivity kinds and kinds with no mode
	 * @param sessions the sessions, ordered by start and then partition
	 * @param counts the counts of the run
	 */
	public record Result(String streamId, List<SessionInterval> sessions, Counts counts) {
	}
}
