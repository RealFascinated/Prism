package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.DocumentStore.StoredActor;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.document.Touches;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay.BlindStart;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Reads actors back from what is stored of them.
 */
@Component
public class ActorLoader {

	private static final int ACTORS_PER_READ = 500;
	private static final int ATTEMPTS = 3;

	private final DocumentStore documentStore;
	private final LiveSessions liveSessions;
	private final ActorEventReader eventReader;
	private final long mostEvents;

	public ActorLoader(DocumentStore documentStore, LiveSessions liveSessions, ActorEventReader eventReader,
		ActorBuildProperties properties) {
		this.documentStore = documentStore;
		this.liveSessions = liveSessions;
		this.eventReader = eventReader;
		this.mostEvents = properties.eventsAtOnce();
	}

	/**
	 * Reads actors as they were last published.
	 *
	 * @param head     what is committed
	 * @param actorIds the actors
	 * @param consumer takes each of them in no particular order, an empty one when nothing is stored of it
	 */
	void documents(KindHead head, Collection<String> actorIds, Consumer<ActorDocument> consumer) {
		for (List<String> chunk : chunks(actorIds, ACTORS_PER_READ)) {
			Map<String, StoredActor> stored = documentStore.read(head.projectId(), head.kind(), head.pins(), chunk);
			Map<String, List<LiveSession>> running = new HashMap<>();
			liveSessions.read(head.build(), head.publishedRevision(), chunk)
				.forEach((session) -> running.computeIfAbsent(session.actorId(), (id) -> new ArrayList<>()).add(session));
			for (String actorId : chunk) {
				StoredActor actor = stored.getOrDefault(actorId, StoredActor.NOTHING);
				consumer.accept(ActorDocument.of(actorId, actor.places(), running.getOrDefault(actorId, List.of()),
					actor.touches()));
			}
		}
	}

	/**
	 * Reads first touches from the events themselves, which can be further than what is published.
	 *
	 * @param head     what is committed
	 * @param plan     the plan of the kind
	 * @param actorIds the actors
	 * @return the first touches of those that have any
	 */
	Map<String, Touches> touches(KindHead head, KindPlan plan, Collection<String> actorIds) {
		Map<String, Touches> touches = new HashMap<>();
		if (plan.readsTouches()) {
			for (List<String> chunk : chunks(actorIds, ACTORS_PER_READ)) {
				documentStore.readTouches(head.projectId(), head.kind(), head.rulesRevision(), chunk, touches::put);
			}
		}
		return touches;
	}

	static List<List<String>> chunks(Collection<String> actorIds, int size) {
		List<String> all = List.copyOf(actorIds);
		List<List<String>> chunks = new ArrayList<>();
		for (int from = 0; from < all.size(); from += size) {
			chunks.add(all.subList(from, Math.min(all.size(), from + size)));
		}
		return chunks;
	}

	/**
	 * Replays the end of actors' histories. The consumer has each actor before many others are read, so it can bound what
	 * all of them take by letting go of the events.
	 *
	 * @param head      what is committed
	 * @param plan      the plan of the kind
	 * @param documents what is published of each actor
	 * @param waiting   the time of the earliest event of each that is not published, in epoch milliseconds
	 * @param floor     the oldest instant that is kept
	 * @param cursor    the last ingest group to read
	 * @param watermark the instant to close the sessions at
	 * @param consumer  takes each actor, with the published sessions it is measured against
	 */
	void replay(KindHead head, KindPlan plan, List<ActorDocument> documents, Map<String, Long> waiting, long floor,
		long cursor, long watermark, Consumer<LiveActor> consumer) {
		for (int from = 0; from < documents.size(); from += ACTORS_PER_READ) {
			Map<String, Loading> loading = new HashMap<>();
			for (ActorDocument document : documents.subList(from, Math.min(documents.size(), from + ACTORS_PER_READ))) {
				List<TrackedSession> sessions = document.sessions();
				loading.put(document.actorId(), new Loading(sessions,
					ReplayStart.of(plan, sessions, waiting.get(document.actorId()), floor)));
			}
			replayChunk(head, plan, loading, floor, cursor, watermark, consumer);
		}
	}

	private void replayChunk(KindHead head, KindPlan plan, Map<String, Loading> remaining, long floor, long cursor,
		long watermark, Consumer<LiveActor> consumer) {
		long lookback = plan.lookbackMillis();
		for (int attempt = 1; !remaining.isEmpty(); attempt++) {
			Map<String, Long> readFrom = HashMap.newHashMap(remaining.size());
			remaining.forEach((actorId, loading) -> {
				loading.begin(new LiveActor(head.projectId(), actorId, plan, loading.start));
				readFrom.put(actorId, Math.max(floor, loading.start - lookback));
			});
			long most = readFrom.size() == 1 ? Long.MAX_VALUE : mostEvents;
			long[] events = {0};
			eventReader.readActors(head.projectId(), head.kind(), plan, readFrom, cursor, most == Long.MAX_VALUE ? most
				: most + 1, (event) -> {
					events[0]++;
					remaining.get(event.actorId()).take(event);
				});
			if (events[0] > most) {
				remaining.values().forEach((loading) -> loading.actor = null);
				Map<String, Long> counts = eventReader.countActors(head.projectId(), head.kind(), plan, readFrom, cursor);
				for (Map<String, Loading> part : partsOf(remaining, counts)) {
					replayChunk(head, plan, part, floor, cursor, watermark, consumer);
				}
				return;
			}
			for (String actorId : List.copyOf(remaining.keySet())) {
				Loading loading = remaining.get(actorId);
				List<BlindStart> blindStarts = loading.actor.changesAt(watermark).unknownStarts();
				if (ReplayStart.isSettled(plan, loading.sessions, loading.quietBefore, blindStarts, loading.start, floor)) {
					loading.finish(blindStarts, floor);
					consumer.accept(loading.actor);
					remaining.remove(actorId);
				} else {
					loading.start = attempt + 1 >= ATTEMPTS ? floor : ReplayStart.widen(plan, loading.sessions,
						loading.quietBefore, blindStarts, loading.start, floor);
				}
			}
		}
	}

	/** Divides actors so that the events of each part fit in memory, as long as those of a single actor do. */
	private List<Map<String, Loading>> partsOf(Map<String, Loading> actors, Map<String, Long> counts) {
		List<Map<String, Loading>> parts = new ArrayList<>();
		long events = Long.MAX_VALUE;
		for (Map.Entry<String, Loading> actor : actors.entrySet()) {
			long added = counts.getOrDefault(actor.getKey(), 0L);
			if (events > mostEvents - added) {
				parts.add(new HashMap<>());
				events = 0;
			}
			parts.getLast().put(actor.getKey(), actor.getValue());
			events += added;
		}
		return parts;
	}

	private static final class Loading {

		private final List<TrackedSession> sessions;
		private long start;
		private boolean quietBefore;
		private LiveActor actor;

		private Loading(List<TrackedSession> sessions, long start) {
			this.sessions = sessions;
			this.start = start;
		}

		private void begin(LiveActor newActor) {
			actor = newActor;
			quietBefore = true;
		}

		private void take(ActorEvent event) {
			if (event.at() >= start) {
				actor.add(event);
			} else if (actor.takes(event)) {
				quietBefore = false;
			}
		}

		private void finish(List<BlindStart> blindStarts, long floor) {
			List<TrackedSession> replaced = new ArrayList<>();
			for (TrackedSession session : sessions) {
				if (session.key().startedAt() >= start || (start <= floor && session.endedAt() >= floor)) {
					replaced.add(session);
				}
			}
			actor.resume(replaced, blindStarts);
		}
	}
}
