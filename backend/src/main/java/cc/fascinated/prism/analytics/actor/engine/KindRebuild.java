package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.ActorShard;
import cc.fascinated.prism.analytics.actor.document.DocumentRows.Target;
import cc.fascinated.prism.analytics.actor.document.DocumentRows;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.document.Observations;
import cc.fascinated.prism.analytics.actor.document.Touches;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.engine.ActorEventReader.Slice;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.StoredRules;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.PartitionResolver;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.actor.tile.DocumentTiles;
import cc.fascinated.prism.analytics.actor.tile.TileChanges;
import cc.fascinated.prism.analytics.actor.tile.TileRuns;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog.Frontier;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntConsumer;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/**
 * Replays every retained event of a kind into a new build. Nothing of the current build is touched, so answers and
 * publishing go on until the result is committed.
 */
@Component
public class KindRebuild {

	private static final int HASH_FACTOR = 0x9E3779B9;
	private static final int MOST_ROW_BYTES = 8 * 1024 * 1024;
	private static final long MOST_TILE_CHANGES = 500_000;
	/** The parts of the memory that hold the replayed actors, the events being read and the counts. */
	private static final int HELD_SHARE = 2;
	private static final int EVENTS_SHARE = 4;
	private static final int COUNTED_SHARE = 8;
	private static final int EVENT_BYTES = 170;
	private static final int CHANGE_BYTES = 16;
	private static final long ACTOR_BYTES = 1500; // the replay of its last session and its first touches
	private static final long LAST_INSTANT = TimeUnit.DAYS.toMillis(0xFFFF);

	private final ActorEventReader eventReader;
	private final DocumentStore documentStore;
	private final TileStore tileStore;
	private final LiveSessions liveSessions;
	private final FirstTouchMaintenance firstTouchMaintenance;
	private final KindPlans plans;
	private final PackRegistry packRegistry;
	private final PartitionResolver partitionResolver;
	private final IngestGroupLog ingestGroupLog;
	private final Clock clock;
	private final long memory;
	private final int parallelism = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
	private final ReentrantLock oneAtATime = new ReentrantLock();

	/**
	 * @param eventReader           reads the retained events
	 * @param documentStore         stores the documents
	 * @param tileStore             stores what they count
	 * @param liveSessions          stores the sessions that are still running
	 * @param firstTouchMaintenance installs the first touches of new rules
	 * @param plans                 makes the plan of the rules
	 * @param packRegistry          resolves the pack of the project
	 * @param partitionResolver     knows the names that are routed to partitions
	 * @param ingestGroupLog        tells which events are stored
	 * @param properties            limits the memory
	 * @param clock                 the current time
	 */
	public KindRebuild(ActorEventReader eventReader, DocumentStore documentStore, TileStore tileStore,
		LiveSessions liveSessions, FirstTouchMaintenance firstTouchMaintenance, KindPlans plans, PackRegistry packRegistry,
		PartitionResolver partitionResolver, IngestGroupLog ingestGroupLog, ActorBuildProperties properties, Clock clock) {
		this.eventReader = eventReader;
		this.documentStore = documentStore;
		this.tileStore = tileStore;
		this.liveSessions = liveSessions;
		this.firstTouchMaintenance = firstTouchMaintenance;
		this.plans = plans;
		this.packRegistry = packRegistry;
		this.partitionResolver = partitionResolver;
		this.ingestGroupLog = ingestGroupLog;
		this.memory = properties.rebuildMemory().toBytes();
		this.clock = clock;
	}

	/**
	 * A finished build that nobody reads yet.
	 *
	 * @param head the head it was built for, at revision 0
	 * @param plan what the events of the kind mean under its rules
	 */
	record Built(KindHead head, KindPlan plan) {
	}

	/**
	 * Builds a kind from its events. Only one rebuild works at a time, so that together they take no more memory than one.
	 *
	 * @param kind   the kind
	 * @param rules  its stored rules; the pending ones are used when there are any
	 * @param build  the ID of the build, never used before
	 * @param signal tells when the result is no longer wanted
	 * @return the finished build
	 */
	Built run(KindHead kind, StoredRules rules, long build, JobSignal signal) {
		try {
			while (!oneAtATime.tryLock(1, TimeUnit.SECONDS)) {
				signal.requireWanted();
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The rebuild was interrupted", exception);
		}
		try {
			return build(kind, rules, build, signal);
		} finally {
			oneAtATime.unlock();
		}
	}

	private Built build(KindHead kind, StoredRules rules, long build, JobSignal signal) {
		String rulesJson = rules.pending() != null ? rules.pending() : rules.published();
		KindPlan plan = plans.plan(kind, rulesJson);
		Map<String, String> routedNames = new HashMap<>();
		partitionResolver.routedNames(kind.projectId()).forEach((name, partition) ->
			routedNames.put(name, partition.toString()));
		Frontier frontier = ingestGroupLog.frontier();
		Instant now = clock.instant();
		long watermark = (frontier.openedAt() != null && frontier.openedAt().isBefore(now) ? frontier.openedAt() : now)
			.toEpochMilli();
		int floorDay = Math.max(KindReducer.floorDay(watermark, kind.retentionDays()),
			(int) Math.floorDiv(kind.historyFromMs(), UtcDays.DAY_MILLIS));
		KindHead head = kind.toBuilder().rulesRevision(rules.revision()).editPending(false).build(build).generation(build)
			.recentGenerations(List.of(build)).jobGeneration(null).publishedRevision(0).readableFrom(0).floorDay(floorDay)
			.documentsFloorDay(floorDay).ingestCursor(frontier.group()).watermarkMs(watermark).voidedRevisions(List.of())
			.routedNames(new RoutedNames(Map.copyOf(routedNames))).build();
		long oldest = (floorDay - 1) * UtcDays.DAY_MILLIS; // sessions that run into the oldest day began before it
		SortedMap<Long, Long> eventsByHour = eventReader.eventsByHour(head.projectId(), head.kind(), plan, oldest);
		Runnable installTouches = rules.pending() == null && rules.everPublished() ? () -> { }
			: () -> firstTouchMaintenance.install(kind.projectId(), kind.kind(), packRegistry.require(kind.projectType()),
				plan.rules(), rules.revision());
		if (eventsByHour.isEmpty()) {
			installTouches.run();
		} else {
			new Replay(head, plan, Math.max(oldest, eventsByHour.firstKey()), eventsByHour, signal).run(installTouches);
		}
		return new Built(head, plan);
	}

	/**
	 * @param slice  what was read
	 * @param events the events for each lane, null when they were more than fit
	 */
	private record ReadSlice(Slice slice, List<List<ActorEvent>> events) {
	}

	/**
	 * Replays the actors of a kind. All of them are begun together. Whenever what is held of them outgrows its share of the
	 * memory, half of them are set aside to be replayed from the start later, so the events are read as often as the memory
	 * demands and no more.
	 */
	private final class Replay {

		private final KindHead head;
		private final KindPlan plan;
		private final JobSignal signal;
		private final long from;
		private final long live;
		private final SortedMap<Long, Long> eventsByHour;
		private final Deque<ActorShard> waiting = new ArrayDeque<>(List.of(ActorShard.EVERYONE));
		private final TileRuns counted = new TileRuns(memory / COUNTED_SHARE / CHANGE_BYTES);
		private final long mostHeld = memory / HELD_SHARE;
		private final long eventsPerSlice = Math.max(1, memory / EVENTS_SHARE / (parallelism + 1) / EVENT_BYTES);

		private Replay(KindHead head, KindPlan plan, long from, SortedMap<Long, Long> eventsByHour, JobSignal signal) {
			this.head = head;
			this.plan = plan;
			this.signal = signal;
			this.from = from;
			this.live = Math.max(from, head.watermarkMs());
			this.eventsByHour = eventsByHour;
		}

		private void run(Runnable installTouches) {
			try (counted; ExecutorService executor = Executors.newCachedThreadPool(
				Thread.ofPlatform().name("actor-engine-replay-", 0).daemon().factory())) {
				try {
					Future<?> touchesInstalled = executor.submit(installTouches);
					while (!waiting.isEmpty()) {
						new Part(executor, waiting.remove()).replay(touchesInstalled);
					}
				} catch (InterruptedException exception) {
					executor.shutdownNow();
					Thread.currentThread().interrupt();
					throw new IllegalStateException("The replay was interrupted", exception);
				} catch (ExecutionException exception) {
					executor.shutdownNow();
					throw new IllegalStateException("The replay failed", exception.getCause());
				} catch (RuntimeException exception) {
					executor.shutdownNow();
					throw exception;
				}
				tileStore.store(head.build(), counted, head.floorDay(), signal::requireWanted);
			}
		}

		private int laneOf(String actorId) {
			return (actorId.hashCode() * HASH_FACTOR >>> 16) % parallelism;
		}

		/**
		 * Replays some of the actors. Every slice of time is read once and its events are spread over the lanes, which fold
		 * the slices in order while the next ones are being read.
		 */
		private final class Part {

			private final ExecutorService executor;
			private final List<Lane> lanes = IntStream.range(0, parallelism).mapToObj((index) -> new Lane()).toList();
			private ActorShard shard;

			private Part(ExecutorService executor, ActorShard shard) {
				this.executor = executor;
				this.shard = shard;
			}

			private void replay(Future<?> touchesInstalled) throws ExecutionException, InterruptedException {
				Deque<Future<ReadSlice>> reading = new ArrayDeque<>();
				Deque<Slice> unread = slicesFrom(from);
				while (!unread.isEmpty() || !reading.isEmpty()) {
					signal.requireWanted();
					while (!unread.isEmpty() && reading.size() < parallelism) {
						Slice slice = unread.remove();
						reading.add(executor.submit(() -> read(slice)));
					}
					ActorShard shardBefore = shard;
					fold(reading.remove().get());
					if (!shard.equals(shardBefore) && !unread.isEmpty()) {
						unread = slicesFrom(unread.element().fromMs());
					}
				}
				signal.requireWanted();
				touchesInstalled.get();
				write();
			}

			private Deque<Slice> slicesFrom(long start) {
				List<Long> starts = start < live ? ReplaySlices.starts(start, live, eventsByHour, eventsPerSlice * shard.count())
					: List.of(live);
				Deque<Slice> slices = new ArrayDeque<>();
				for (int index = 0; index < starts.size(); index++) {
					slices.add(new Slice(starts.get(index), index + 1 < starts.size() ? starts.get(index + 1) : LAST_INSTANT,
						head.ingestCursor(), shard));
				}
				return slices;
			}

			private ReadSlice read(Slice slice) {
				long most = canBeCut(slice) ? 2 * eventsPerSlice : Long.MAX_VALUE;
				List<List<ActorEvent>> events = new ArrayList<>();
				for (int lane = 0; lane < parallelism; lane++) {
					events.add(new ArrayList<>());
				}
				long[] count = {0};
				eventReader.readSlice(head.projectId(), head.kind(), plan, slice, (event) -> {
					if (++count[0] <= most) {
						events.get(laneOf(event.actorId())).add(event);
					} else if (count[0] == most + 1) {
						events.forEach(List::clear);
					}
				});
				return new ReadSlice(slice, count[0] > most ? null : events);
			}

			private boolean canBeCut(Slice slice) {
				return slice.toMs() - slice.fromMs() > 1 || slice.shard().canBeHalved();
			}

			/** Folds a slice, in pieces when its events do not fit at once because they are close together or of few actors. */
			private void fold(ReadSlice read) throws ExecutionException, InterruptedException {
				Slice slice = read.slice();
				if (read.events() != null) {
					boolean holdsOthers = !slice.shard().equals(shard);
					inParallel((index) -> lanes.get(index).fold(slice, read.events().get(index), holdsOthers ? shard : null));
					limitMemory();
				} else if (slice.toMs() - slice.fromMs() > 1) {
					long middle = slice.fromMs() + (slice.toMs() - slice.fromMs()) / 2;
					fold(read(new Slice(slice.fromMs(), middle, slice.upTo(), shard)));
					fold(read(new Slice(middle, slice.toMs(), slice.upTo(), shard)));
				} else {
					halve();
					fold(read(new Slice(slice.fromMs(), slice.toMs(), slice.upTo(), shard)));
				}
			}

			/** Packs what is held once it outgrows its share, and sets actors aside only when little room is gained by that. */
			private void limitMemory() throws ExecutionException, InterruptedException {
				if (heldBytes() <= mostHeld) {
					return;
				}
				inParallel((index) -> lanes.get(index).pack());
				while (heldBytes() > mostHeld / 4 * 3 && shard.canBeHalved()
					&& lanes.stream().mapToInt((lane) -> lane.actors.size()).sum() > 1) {
					halve();
				}
			}

			private long heldBytes() {
				return lanes.stream().mapToLong(Lane::heldBytes).sum();
			}

			private void halve() {
				waiting.add(shard.secondHalf());
				shard = shard.firstHalf();
				lanes.forEach((lane) -> lane.actors.keySet().removeIf((actorId) -> !shard.contains(actorId)));
			}

			private void write() throws ExecutionException, InterruptedException {
				if (plan.readsTouches()) {
					Output unseen = new Output();
					documentStore.readTouches(head.projectId(), head.kind(), head.rulesRevision(), shard, (actorId, first) -> {
						ReplayedActor actor = lanes.get(laneOf(actorId)).actors.get(actorId);
						if (actor != null) {
							actor.touches = first;
						} else {
							unseen.add(ActorDocument.empty(actorId).with(first));
						}
					});
					unseen.flush();
				}
				inParallel((index) -> lanes.get(index).writeDocuments());
			}

			private void inParallel(IntConsumer work) throws ExecutionException, InterruptedException {
				List<Future<?>> running = new ArrayList<>();
				for (int lane = 0; lane < lanes.size(); lane++) {
					int index = lane;
					running.add(executor.submit(() -> work.accept(index)));
				}
				for (Future<?> lane : running) {
					lane.get();
				}
			}
		}

		private final class Lane {

			private final Map<String, ReplayedActor> actors = new HashMap<>();

			private void fold(Slice slice, List<ActorEvent> events, ActorShard only) {
				for (ActorEvent event : events) {
					if (only == null || only.contains(event.actorId())) {
						actors.computeIfAbsent(event.actorId(), ReplayedActor::new).add(event);
					}
				}
				if (slice.toMs() <= head.watermarkMs()) {
					actors.values().forEach((actor) -> actor.fold(slice.toMs() - 1));
				}
			}

			private void pack() {
				actors.values().forEach(ReplayedActor::pack);
			}

			private long heldBytes() {
				return actors.values().stream().mapToLong(ReplayedActor::heldBytes).sum();
			}

			private void writeDocuments() {
				Output output = new Output();
				for (Iterator<ReplayedActor> iterator = actors.values().iterator(); iterator.hasNext();) {
					output.add(iterator.next().finish());
					iterator.remove();
				}
				output.flush();
			}
		}

		private final class ReplayedActor {

			private final LiveActor live;
			private final boolean hasSessions = !plan.lanes().isEmpty();
			private Touches touches = Touches.NONE;
			/** What is known without the finished sessions and the observations. */
			private ActorDocument packed;
			private long packedBytes;
			private List<TrackedSession> finished = new ArrayList<>();
			private long finishedBytes;
			private Observations observations = new Observations();

			private ReplayedActor(String actorId) {
				this.live = new LiveActor(head.projectId(), actorId, plan, 0);
				this.packed = ActorDocument.empty(actorId);
			}

			private void add(ActorEvent event) {
				observations.add(plan, event);
				if (hasSessions) {
					live.add(event);
				}
			}

			private void fold(long upTo) {
				if (hasSessions) {
					live.fold(upTo).forEach((interval) -> {
						TrackedSession session = TrackedSession.of(interval, head.watermarkMs());
						finished.add(session);
						finishedBytes += session.bytes();
					});
				}
			}

			private long heldBytes() {
				return ACTOR_BYTES + packedBytes + finishedBytes + observations.bytes();
			}

			/** Puts what is known into the form of a document, which takes much less memory. */
			private void pack() {
				packed = packed.with(finished, List.of()).with(observations, head.floorDay());
				packedBytes = packed.bytes();
				finished = new ArrayList<>();
				finishedBytes = 0;
				observations = new Observations();
			}

			private ActorDocument finish() {
				if (hasSessions) {
					finished.addAll(live.changesAt(head.watermarkMs()).changed());
				}
				pack();
				return packed.from(head.floorDay()).with(touches);
			}
		}

		private final class Output {

			private final Target target = new Target(head.projectId(), head.kind(), head.generation(), null, head.floorDay(),
				head.floorDay());
			private DocumentRows rows = new DocumentRows();
			private TileChanges counts = new TileChanges();
			private DocumentTiles tiles = newTiles();
			private List<LiveSession> live = new ArrayList<>();

			private void add(ActorDocument document) {
				ActorDocument nothing = ActorDocument.empty(document.actorId());
				rows.add(target, nothing, document);
				tiles.replace(nothing, document);
				LiveSessions.addChanges(nothing, document, live);
				if (rows.bytes() >= MOST_ROW_BYTES || counts.size() >= MOST_TILE_CHANGES) {
					flush();
				}
			}

			private DocumentTiles newTiles() {
				return new DocumentTiles(counts, plan, head.routedNames(), head.floorDay(), head.floorDay());
			}

			private void flush() {
				signal.requireWanted();
				documentStore.insertHistory(rows);
				counted.add(counts);
				liveSessions.write(head.build(), 0, live);
				rows = new DocumentRows();
				counts = new TileChanges();
				tiles = newTiles();
				live = new ArrayList<>();
			}
		}
	}
}
