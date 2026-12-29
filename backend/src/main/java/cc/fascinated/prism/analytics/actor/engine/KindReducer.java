package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.DocumentRows.Target;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.document.Observations;
import cc.fascinated.prism.analytics.actor.document.Touches;
import cc.fascinated.prism.analytics.actor.engine.LiveActor.Changes;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay.BlindStart;
import cc.fascinated.prism.analytics.actor.tile.DocumentTiles;
import cc.fascinated.prism.analytics.actor.tile.TileChanges;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Keeps one actor kind up to date. It holds the documents of the actors that are around in memory, adds every new event
 * to them, and works out per tick which documents change and by how much that moves the counts over all actors. An event
 * of any age is the same to it: the actor it belongs to is read back and its document written anew.
 */
final class KindReducer {

	/** Events this much older than the watermark are folded into the replay; one that comes later is replayed again. */
	private static final long CHECKPOINT_DISTANCE_MILLIS = TimeUnit.MINUTES.toMillis(5);
	private static final int ACTORS_AT_ONCE = 2000;
	/** What is remembered of an actor with news takes about as much memory as this many events. */
	private static final int EVENTS_PER_ACTOR = 4;

	private final KindPlan plan;
	private final ActorLoader loader;
	private final DocumentStore documentStore;
	private final boolean hasSessions;
	private final long lookback;
	private final Map<String, ActorState> actors = new HashMap<>();
	private final Map<String, Observations> observed = new HashMap<>();
	private final Set<String> dirty = new HashSet<>();
	private long heldEvents;
	/** The actors to replay, each with the time of its earliest event that is not published. */
	private final Map<String, Long> toReplay = new HashMap<>();

	private KindHead head;
	private long knownFrom;

	KindReducer(KindHead head, KindPlan plan, ActorLoader loader, DocumentStore documentStore) {
		this.head = head;
		this.plan = plan;
		this.loader = loader;
		this.documentStore = documentStore;
		this.hasSessions = !plan.lanes().isEmpty();
		this.lookback = plan.lookbackMillis();
		this.knownFrom = settledBefore(head.watermarkMs());
	}

	private static final class ActorState {

		/** What is published, null until it is read. */
		private ActorDocument document;
		/** The replay of the actor's last sessions, null for a kind without sessions. */
		private LiveActor live;
		private long lastEventAt = Long.MIN_VALUE;

		/** Tells whether everything about the actor is before a time, so that it can be read back when it returns. */
		private boolean isSettled(long before) {
			return lastEventAt < before && (live == null || live.isSettled(before));
		}
	}

	/**
	 * Finds the actors whose sessions can still change, or have changed since what is published.
	 *
	 * @param eventReader  reads the recent events
	 * @param liveSessions knows the sessions that still run
	 */
	void open(ActorEventReader eventReader, LiveSessions liveSessions) {
		if (hasSessions) {
			toReplay.putAll(eventReader.actorsSince(head.projectId(), head.kind(), plan, knownFrom, head.ingestCursor()));
			liveSessions.read(head.build(), head.publishedRevision(), null)
				.forEach((session) -> toReplay.merge(session.actorId(), head.watermarkMs(), Math::min));
		}
	}

	KindHead head() {
		return head;
	}

	/**
	 * Takes the next event of the feed. Every event is added exactly once.
	 *
	 * @param event an event of the kind
	 */
	void add(ActorEvent event) {
		String actorId = event.actorId();
		ActorState state = actors.get(actorId);
		if (state == null || state.document == null || !Observations.isKnown(plan, event, state.document)) {
			observed.computeIfAbsent(actorId, (id) -> new Observations()).add(plan, event);
		}
		if (state != null) {
			state.lastEventAt = Math.max(state.lastEventAt, event.at());
		}
		if (!hasSessions || event.at() < head.floorDay() * UtcDays.DAY_MILLIS
			|| plan.lanes().stream().noneMatch((lane) -> lane.takes(event))) {
			return;
		}
		if ((state == null || state.live == null) && !toReplay.containsKey(actorId) && event.at() >= knownFrom + lookback) {
			state = stateOf(actorId);
			state.live = new LiveActor(head.projectId(), actorId, plan, knownFrom + lookback);
			state.lastEventAt = event.at();
		}
		if (state != null && state.live != null && state.live.add(event)) {
			dirty.add(actorId);
			heldEvents++;
		} else {
			replayAgain(actorId, event.at());
		}
	}

	/**
	 * Tells how much memory waits for the next commit. A late event takes none of its own, because its actor is read back.
	 *
	 * @return the memory, as a number of events
	 */
	long waiting() {
		return heldEvents + (long) EVENTS_PER_ACTOR * (observed.size() + toReplay.size());
	}

	private ActorState stateOf(String actorId) {
		return actors.computeIfAbsent(actorId, (id) -> new ActorState());
	}

	private void replayAgain(String actorId, long from) {
		ActorState state = actors.get(actorId);
		long earliest = from;
		if (state != null && state.live != null) {
			earliest = Math.min(earliest, state.live.unpublishedFrom());
			state.live = null;
		}
		dirty.remove(actorId);
		toReplay.merge(actorId, earliest, Math::min);
	}

	/**
	 * Works out the next commit. What it holds in memory is already the state after it, so a commit that fails takes the
	 * whole reducer with it.
	 *
	 * @param cursor    the last ingest group that was added
	 * @param watermark the instant to close sessions at, in epoch milliseconds
	 * @param rows      receives the changed documents
	 * @return the commit
	 */
	Publication prepare(long cursor, long watermark, RecentRows rows) {
		int floorDay = Math.max(head.floorDay(), floorDay(watermark, head.retentionDays()));
		KindHead next = head.toBuilder().publishedRevision(head.publishedRevision() + 1).ingestCursor(cursor)
			.watermarkMs(watermark).floorDay(floorDay).build();
		Commit commit = new Commit(next, rows);
		Set<String> due = dueActors(next);
		for (List<String> some : ActorLoader.chunks(due, ACTORS_AT_ONCE)) {
			change(some, commit);
		}
		observed.clear();
		dirty.clear();
		heldEvents = 0;
		if (floorDay > head.floorDay()) {
			trimOthers(commit, due, floorDay);
		}
		return commit.publication();
	}

	/**
	 * Finds the actors a commit can change: those with news, those that time alone changes and, when a day expires, every
	 * actor in memory.
	 */
	private Set<String> dueActors(KindHead next) {
		Set<String> due = new HashSet<>(dirty);
		due.addAll(observed.keySet());
		due.addAll(toReplay.keySet());
		boolean floorMoves = next.floorDay() > head.floorDay();
		actors.forEach((actorId, state) -> {
			if (floorMoves) {
				due.add(actorId);
			}
			if (state.live != null && state.live.deadline() <= next.watermarkMs()) {
				due.add(actorId);
				dirty.add(actorId);
			}
		});
		return due;
	}

	/** Works out the new documents of some actors, and lets go of the ones that had only old news. */
	private void change(List<String> actorIds, Commit commit) {
		KindHead next = commit.next;
		readDocuments(actorIds);
		Map<String, Changes> changes = sessionChanges(actorIds, next);
		Map<String, Touches> touches = changedTouches(actorIds);
		for (String actorId : actorIds) {
			ActorState state = actors.get(actorId);
			ActorDocument before = state.document;
			ActorDocument document = before;
			Changes sessions = changes.get(actorId);
			if (sessions != null) {
				document = document.with(sessions.changed(), sessions.removed());
			}
			Observations observations = observed.get(actorId);
			if (observations != null) {
				document = document.with(observations, next.floorDay());
			}
			if (touches.containsKey(actorId)) {
				document = document.with(touches.get(actorId));
			}
			if (next.floorDay() > head.floorDay()) {
				document = document.from(next.floorDay());
			}
			commit.add(before, document);
			state.document = document;
			if (state.isSettled(knownFrom)) {
				actors.remove(actorId);
			}
		}
	}

	/**
	 * @param watermark     an instant in epoch milliseconds
	 * @param retentionDays how many days are kept
	 * @return the oldest day kept at that instant, in days since the epoch
	 */
	static int floorDay(long watermark, int retentionDays) {
		return (int) (Math.floorDiv(watermark, UtcDays.DAY_MILLIS) - retentionDays + 1);
	}

	private void readDocuments(List<String> actorIds) {
		List<String> missing = actorIds.stream().filter((actorId) -> stateOf(actorId).document == null).toList();
		if (!missing.isEmpty()) {
			loader.documents(head, missing, (document) -> stateOf(document.actorId()).document = document);
		}
	}

	private Map<String, Changes> sessionChanges(List<String> actorIds, KindHead next) {
		Map<String, Changes> changes = new HashMap<>();
		replay(actorIds, next, changes);
		for (String actorId : actorIds) {
			if (dirty.contains(actorId)) {
				LiveActor live = actors.get(actorId).live;
				Changes found = live.changesAt(next.watermarkMs());
				if (found.unknownStarts().isEmpty()) {
					changes.put(actorId, settled(live, found));
				} else {
					replayAgain(actorId, found.unknownStarts().stream().mapToLong(BlindStart::at).min().getAsLong());
				}
			}
		}
		replay(actorIds, next, changes);
		return changes;
	}

	/** Folds the events of the actor right away, because all of them together can be more than fits in memory. */
	private static Changes settled(LiveActor live, Changes changes) {
		live.accept(changes);
		live.fold(changes.watermark() - CHECKPOINT_DISTANCE_MILLIS);
		return changes;
	}

	private void replay(List<String> actorIds, KindHead next, Map<String, Changes> changes) {
		Map<String, Long> waiting = new HashMap<>();
		List<ActorDocument> documents = new ArrayList<>();
		for (String actorId : actorIds) {
			Long from = toReplay.remove(actorId);
			if (from != null) {
				waiting.put(actorId, from);
				documents.add(actors.get(actorId).document);
			}
		}
		if (waiting.isEmpty()) {
			return;
		}
		loader.replay(head, plan, documents, waiting, next.floorDay() * UtcDays.DAY_MILLIS, next.ingestCursor(),
			next.watermarkMs(), (live) -> {
				ActorState state = actors.get(live.actorId());
				state.live = live;
				changes.put(live.actorId(), settled(live, live.changesAt(next.watermarkMs())));
			});
	}

	private Map<String, Touches> changedTouches(List<String> actorIds) {
		List<String> outdated = actorIds.stream().filter((actorId) -> observed.containsKey(actorId)
			&& observed.get(actorId).changesTouches(actors.get(actorId).document.touches())).toList();
		return outdated.isEmpty() ? Map.of() : loader.touches(head, plan, outdated);
	}

	/**
	 * Takes what is older than the new floor out of every actor that was not in memory.
	 */
	private void trimOthers(Commit commit, Set<String> changed, int floorDay) {
		List<String> others = documentStore.actorsBefore(head.projectId(), head.kind(), head.pins(),
			floorDay * UtcDays.DAY_MILLIS).stream().filter((actorId) -> !changed.contains(actorId)).toList();
		loader.documents(head, others, (document) -> commit.add(document, document.from(floorDay)));
	}

	/**
	 * Takes note that the last prepared commit is stored, and lets go of the actors nothing more is expected of.
	 *
	 * @param committedHead what is committed now
	 */
	void committed(KindHead committedHead) {
		head = committedHead;
		long settledBefore = settledBefore(head.watermarkMs());
		if (settledBefore > knownFrom) {
			knownFrom = settledBefore;
			actors.values().removeIf((state) -> state.isSettled(settledBefore));
		}
	}

	private long settledBefore(long watermark) {
		return watermark - lookback - 2 * CHECKPOINT_DISTANCE_MILLIS;
	}

	/**
	 * Collects what one commit changes.
	 */
	private final class Commit {

		private final KindHead next;
		private final RecentRows rows;
		private final long rowsBefore;
		private final Target target;
		private final TileChanges counts = new TileChanges();
		private final DocumentTiles tiles;
		private final List<LiveSession> live = new ArrayList<>();

		private Commit(KindHead next, RecentRows rows) {
			this.next = next;
			this.rows = rows;
			this.rowsBefore = rows.added();
			this.target = new Target(next.projectId(), next.kind(), next.recentGeneration(), next.publishedRevision(),
				next.floorDay(), head.floorDay());
			this.tiles = new DocumentTiles(counts, plan, next.routedNames(), head.floorDay(), next.floorDay());
		}

		private void add(ActorDocument before, ActorDocument after) {
			rows.add(target, before, after);
			tiles.replace(before, after);
			LiveSessions.addChanges(before, after, live);
		}

		private Publication publication() {
			boolean changesAnything = rows.added() > rowsBefore || !counts.isEmpty() || !live.isEmpty();
			return new Publication(head, changesAnything ? next
				: next.toBuilder().publishedRevision(head.publishedRevision()).build(), counts, live);
		}
	}
}
