package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.TrackedSession.Key;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayLane;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay.BlindStart;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The sessions of one actor while they can still change. Events up to a checkpoint are folded into the replays; the
 * newer ones are held in order, so an event that arrives a little late is replayed in its place. Closing the actor at a
 * watermark replays only the held events on a copy, which costs the same however long the session has been running.
 * An event older than the checkpoint is refused, and the actor has to be loaded again from its stored events.
 */
final class LiveActor {

	private final UUID projectId;
	private final String actorId;
	private final KindPlan plan;
	private final List<Lane> lanes;
	private final Set<BlindStart> settledBlindStarts = new HashSet<>();
	private final Map<Key, TrackedSession> stored = new HashMap<>();
	private long checkpoint;
	private long lastEventAt = Long.MIN_VALUE;
	private long deadline = Long.MAX_VALUE;
	private long unpublishedFrom = Long.MAX_VALUE;

	/**
	 * Creates an actor with no events. An event from before the given time is refused, because what the actor did until then
	 * is not known here.
	 *
	 * @param projectId the project
	 * @param actorId the actor
	 * @param plan the plan of the actor's kind
	 * @param knownFrom the time in epoch milliseconds from which on every event is added
	 */
	LiveActor(UUID projectId, String actorId, KindPlan plan, long knownFrom) {
		this.projectId = projectId;
		this.actorId = actorId;
		this.plan = plan;
		this.lanes = plan.lanes().stream().map(Lane::new).toList();
		this.checkpoint = knownFrom - 1;
	}

	String actorId() {
		return actorId;
	}

	/**
	 * Takes what is already stored of the actor as the state later changes are measured against.
	 *
	 * @param sessions the stored sessions from the actor's first event here on
	 * @param blindStarts the streams that are known to have begun without a join
	 */
	void resume(List<TrackedSession> sessions, List<BlindStart> blindStarts) {
		sessions.forEach((session) -> stored.put(session.key(), session));
		settledBlindStarts.addAll(blindStarts);
	}

	/**
	 * @param event an event of the actor
	 * @return whether the event can change the actor's sessions
	 */
	boolean takes(ActorEvent event) {
		return lanes.stream().anyMatch((lane) -> lane.definition.takes(event));
	}

	/**
	 * Adds one event.
	 *
	 * @param event the event
	 * @return {@code false} when the event is older than what is known or already folded in
	 */
	boolean add(ActorEvent event) {
		for (Lane lane : lanes) {
			if (lane.definition.takes(event)) {
				if (event.at() <= checkpoint) {
					return false;
				}
				lane.hold(lane.definition.toReplay(event));
				lastEventAt = Math.max(lastEventAt, event.at());
				unpublishedFrom = Math.min(unpublishedFrom, event.at());
			}
		}
		return true;
	}

	/**
	 * Works out what storing the actor's current sessions would change. Nothing here changes until {@link #accept}. An event
	 * at or after the watermark waits for a later one, so nothing stored lies after the watermark.
	 *
	 * @param watermark the instant the sessions are closed at, in epoch milliseconds
	 * @return the changes
	 */
	Changes changesAt(long watermark) {
		Closed closed = closeAt(watermark);
		Map<Key, TrackedSession> next = HashMap.newHashMap(closed.sessions.size());
		List<TrackedSession> changed = new ArrayList<>();
		for (SessionInterval interval : closed.sessions) {
			TrackedSession session = TrackedSession.of(interval, watermark);
			next.put(session.key(), session);
			if (!session.equals(stored.get(session.key()))) {
				changed.add(session);
			}
		}
		List<Key> removed = stored.keySet().stream().filter((key) -> !next.containsKey(key)).toList();
		return new Changes(actorId, watermark, changed, removed, closed.unknownStarts, next, closed.deadline);
	}

	private Closed closeAt(long watermark) {
		List<SessionReplay.Result> results = new ArrayList<>(lanes.size());
		List<BlindStart> unknownStarts = new ArrayList<>();
		long nextDeadline = Long.MAX_VALUE;
		for (Lane lane : lanes) {
			SessionReplay replay = lane.replay.copy();
			int ready = lane.heldUpTo(watermark - 1);
			replay.feed(lane.held.subList(0, ready));
			if (ready < lane.held.size()) {
				nextDeadline = Math.min(nextDeadline, lane.held.get(ready).at());
			}
			nextDeadline = Math.min(nextDeadline, replay.nextDeadline(watermark));
			results.add(replay.finish(watermark));
			replay.blindStarts().stream().filter((start) -> !settledBlindStarts.contains(start)).forEach(unknownStarts::add);
		}
		return new Closed(plan.topology().build(projectId, plan.rules(), results), unknownStarts, nextDeadline);
	}

	/**
	 * Makes changes the stored state, once they are written.
	 *
	 * @param changes the changes last worked out
	 */
	void accept(Changes changes) {
		stored.clear();
		stored.putAll(changes.next);
		deadline = changes.deadline;
		unpublishedFrom = Long.MAX_VALUE;
		for (Lane lane : lanes) {
			int published = lane.heldUpTo(changes.watermark - 1);
			if (published < lane.held.size()) {
				unpublishedFrom = Math.min(unpublishedFrom, lane.held.get(published).at());
			}
		}
	}

	/**
	 * @return the time of the earliest event whose effect is not published, {@link Long#MAX_VALUE} without one
	 */
	long unpublishedFrom() {
		return unpublishedFrom;
	}

	/**
	 * Folds the older events in and lets go of the sessions no later event can change.
	 *
	 * @param upTo the new checkpoint in epoch milliseconds, at or before the watermark of the changes last accepted
	 * @return the sessions let go, in their final form
	 */
	List<SessionInterval> fold(long upTo) {
		if (upTo <= checkpoint) {
			return List.of();
		}
		checkpoint = upTo;
		long settledBefore = upTo;
		List<Range> closed = new ArrayList<>();
		for (Lane lane : lanes) {
			List<ReplayEvent> ready = lane.held.subList(0, lane.heldUpTo(upTo));
			lane.replay.feed(ready);
			ready.clear();
			settledBefore = Math.min(settledBefore, lane.replay.unsettledFrom(upTo));
			lane.replay.collectClosed(closed);
		}
		if (closed.isEmpty()) {
			return List.of();
		}
		settledBefore = untouchedBefore(closed, settledBefore);
		List<SessionReplay.Result> taken = new ArrayList<>(lanes.size());
		boolean anyTaken = false;
		for (Lane lane : lanes) {
			SessionReplay.Result result = lane.replay.takeClosed(settledBefore);
			taken.add(result);
			anyTaken |= !result.sessions().isEmpty();
		}
		if (!anyTaken) {
			return List.of();
		}
		long letGoBefore = settledBefore;
		stored.values().removeIf((session) -> session.endedAt() < letGoBefore);
		return plan.topology().build(projectId, plan.rules(), taken);
	}

	/**
	 * Moves a time back over every closed session that reaches it, so no session kept overlaps one let go. Sessions of
	 * different streams are combined where they overlap.
	 */
	private static long untouchedBefore(List<Range> closed, long time) {
		List<Range> newestFirst = new ArrayList<>(closed);
		newestFirst.sort((first, second) -> Long.compare(second.end(), first.end()));
		long before = time;
		for (Range session : newestFirst) {
			if (session.end() < before) {
				break;
			}
			before = Math.min(before, session.start());
		}
		return before;
	}

	/**
	 * @return the first watermark at which the sessions change without another event
	 */
	long deadline() {
		return deadline;
	}

	/**
	 * Tells whether the actor can be dropped: it was quiet long enough that a join starts afresh, and only a join can
	 * start without looking at the stored sessions.
	 *
	 * @param before the time its last event must be older than, in epoch milliseconds
	 * @return whether it can be dropped
	 */
	boolean isSettled(long before) {
		return lastEventAt < before && stored.values().stream().noneMatch(TrackedSession::live);
	}

	/**
	 * What a watermark changes about the sessions of one actor.
	 *
	 * @param actorId       the actor
	 * @param watermark     the watermark the sessions were closed at
	 * @param changed       the sessions that are new or different
	 * @param removed       the stored sessions that no longer exist
	 * @param unknownStarts the streams that began without a join, which only the stored history can explain
	 * @param next          the sessions once the changes are stored
	 * @param deadline      the first watermark at which the sessions change without another event
	 */
	record Changes(String actorId, long watermark, List<TrackedSession> changed, List<Key> removed,
		List<BlindStart> unknownStarts, Map<Key, TrackedSession> next, long deadline) {
	}

	private record Closed(List<SessionInterval> sessions, List<BlindStart> unknownStarts, long deadline) {
	}

	/**
	 * One replay of the actor and the events not folded into it yet.
	 */
	private static final class Lane {

		private final ReplayLane definition;
		private final SessionReplay replay;
		private final List<ReplayEvent> held = new ArrayList<>();
		private boolean sorted = true;

		private Lane(ReplayLane definition) {
			this.definition = definition;
			this.replay = definition.newReplay();
		}

		private void hold(ReplayEvent event) {
			sorted = sorted && (held.isEmpty() || ReplayEvent.ORDER.compare(held.getLast(), event) <= 0);
			held.add(event);
		}

		/**
		 * @return how many of the held events, in replay order, are at or before a time
		 */
		private int heldUpTo(long time) {
			if (!sorted) {
				held.sort(ReplayEvent.ORDER);
				sorted = true;
			}
			int count = held.size();
			while (count > 0 && held.get(count - 1).at() > time) {
				count--;
			}
			return count;
		}
	}
}
