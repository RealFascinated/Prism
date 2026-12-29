package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.engine.Compactor.StoredSizes;
import cc.fascinated.prism.analytics.actor.engine.KindHead.KindKey;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.MarkedJob;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.Replacement;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.StoredRules;
import cc.fascinated.prism.analytics.actor.engine.KindRebuild.Built;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog.Frontier;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Keeps the documents and tiles of every actor kind current. Each pass reads the events stored since the pass before,
 * works out what they change and commits it with one update of the kind's row, so a reader sees all of a pass or none.
 * Beside that the changed documents are merged into the complete ones now and then, and a kind whose rules or stored
 * events changed is replayed into a new build.
 * <p>
 * One backend at a time holds the lease and does this work. Everything kept in memory can be read back from what is
 * committed, so after any failure a kind is simply opened again.
 */
@Component
public class ActorEngine {

	private static final Logger LOGGER = LoggerFactory.getLogger(ActorEngine.class);
	private static final int JOBS_AT_ONCE = 2;
	private static final long IDLE_COMMIT_MILLIS = TimeUnit.SECONDS.toMillis(30);
	private static final long SIZE_CHECK_MILLIS = TimeUnit.MINUTES.toMillis(1);
	private static final int MANY_VOIDED_REVISIONS = 100;
	private static final long RETRY_MILLIS = TimeUnit.MINUTES.toMillis(1);
	private static final long LEAST_BACKOFF_MILLIS = TimeUnit.SECONDS.toMillis(1);
	private static final long MOST_BACKOFF_MILLIS = TimeUnit.MINUTES.toMillis(5);

	private final UUID owner = UUID.randomUUID();
	private final KindHeads heads;
	private final KindPlans plans;
	private final ActorEventReader eventReader;
	private final DocumentStore documentStore;
	private final LiveSessions liveSessions;
	private final ActorLoader loader;
	private final Publisher publisher;
	private final Compactor compactor;
	private final KindRebuild rebuild;
	private final EngineCleanup cleanup;
	private final EngineJobRunner jobRunner;
	private final IngestGroupLog ingestGroupLog;
	private final ActorBuildProperties properties;
	private final Clock clock;

	private final Map<KindKey, KindReducer> reducers = new HashMap<>();
	private final Map<KindKey, EngineJob> jobs = new HashMap<>();
	private final Map<KindKey, Attempts> attempts = new HashMap<>();
	/** The kinds of which every event up to the feed cursor was given to a reducer, or did not exist. */
	private final Set<KindKey> followed = new HashSet<>();
	/** What each kind had published when old data was last removed; nobody reads anything older any more by the next time. */
	private final Map<KindKey, Long> publishedAtCleanup = new HashMap<>();
	private long feedCursor;
	private boolean leading;
	private long idleCommittedAt;
	private long sizesCheckedAt;
	private Future<Void> runningCleanup;
	private long cleanedAt;

	/**
	 * @param heads          the committed state of every kind
	 * @param plans          the plans of the kinds
	 * @param eventReader    reads stored events
	 * @param documentStore  reads and stores documents
	 * @param liveSessions   reads the running sessions
	 * @param loader         brings actors back into memory
	 * @param publisher      commits what a pass changed
	 * @param compactor      merges changed documents
	 * @param rebuild        replays a kind
	 * @param cleanup        removes what no kind names any more
	 * @param jobRunner      runs compactions, rebuilds and cleanups
	 * @param ingestGroupLog tells which events are stored
	 * @param properties     the timing
	 * @param clock          the current time
	 */
	public ActorEngine(KindHeads heads, KindPlans plans, ActorEventReader eventReader, DocumentStore documentStore,
		LiveSessions liveSessions, ActorLoader loader, Publisher publisher, Compactor compactor, KindRebuild rebuild,
		EngineCleanup cleanup, EngineJobRunner jobRunner, IngestGroupLog ingestGroupLog, ActorBuildProperties properties,
		Clock clock) {
		this.heads = heads;
		this.plans = plans;
		this.eventReader = eventReader;
		this.documentStore = documentStore;
		this.liveSessions = liveSessions;
		this.loader = loader;
		this.publisher = publisher;
		this.compactor = compactor;
		this.rebuild = rebuild;
		this.cleanup = cleanup;
		this.jobRunner = jobRunner;
		this.ingestGroupLog = ingestGroupLog;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * A running compaction or rebuild.
	 *
	 * @param kind          the kind as it was when the job started
	 * @param generation    the generation the job writes
	 * @param merged        the generations of changed documents a compaction merges, null for a rebuild
	 * @param froze         whether this compaction ended the last of those generations itself
	 * @param rulesRevision the revision of the rules the job follows
	 * @param signal        ends the job
	 * @param result        the new build, null from a compaction
	 */
	private record EngineJob(KindHead kind, long generation, List<Long> merged, boolean froze, long rulesRevision,
		JobSignal signal, Future<Built> result) {
	}

	/** What the engine remembers of a kind to decide when to try things. */
	private static final class Attempts {

		private int publishFailures;
		private long publishAgainAt;
		private long jobAgainAt;
	}

	/**
	 * Runs one pass: publishes everything stored so far, commits finished jobs and starts due ones. A backend without
	 * the lease does nothing. A failure of one kind leaves the others unaffected.
	 */
	public synchronized void tick() {
		if (!heads.holdLease(owner, properties.leaseLifetime())) {
			stepDown();
			return;
		}
		giveUpRevokedJobs();
		Frontier frontier = ingestGroupLog.frontier();
		long now = clock.millis();
		long watermark = frontier.openedAt() == null ? now
			: Math.min(now, frontier.openedAt().toEpochMilli()); // a write that has begun may hold events this old
		Map<KindKey, KindHead> kinds = openKinds();
		if (!leading) {
			leading = true;
			cleanedAt = now;
			feedCursor = kinds.values().stream().filter(KindHead::isBuilt).mapToLong(KindHead::ingestCursor).min()
				.orElse(frontier.group());
		}
		joinKinds(kinds, watermark, now);
		follow(kinds, frontier.group(), watermark);
		finishJobs(kinds, watermark, now);
		startJobs(kinds, now);
		commitIdleKinds(kinds, watermark, now);
		cleanUp(kinds, now);
	}

	/** Gives the lease back so another backend can start at once. */
	public synchronized void close() {
		stepDown();
		heads.releaseLease(owner);
	}

	/**
	 * Drops everything kept in memory, for when a pass broke off at a point that says nothing about how much of it is
	 * right. The next pass reads it back from what is committed.
	 */
	public synchronized void startOver() {
		stepDown();
	}

	private void stepDown() {
		leading = false;
		jobs.values().forEach((job) -> job.signal.cancel());
		jobs.clear();
		reducers.clear();
		followed.clear();
		attempts.clear();
		publishedAtCleanup.clear();
	}

	/**
	 * Gives up the jobs that nobody may commit any more, because their project came under maintenance or is gone, and the
	 * ones an earlier engine left behind. The maintenance waits for this, so it comes before everything of a pass that can
	 * fail and reads no more than it needs.
	 */
	private void giveUpRevokedJobs() {
		Map<KindKey, MarkedJob> marked = new HashMap<>();
		heads.markedJobs().forEach((mark) -> marked.put(mark.kind(), mark));
		jobs.forEach((key, job) -> {
			MarkedJob mark = marked.get(key);
			if (mark == null || mark.fenced() || mark.epoch() != job.kind.epoch()) {
				job.signal.cancel();
			}
		});
		jobs.values().removeIf((job) -> job.signal.isCancelled() && job.result.isDone());
		marked.forEach((key, mark) -> {
			if (!jobs.containsKey(key)) {
				heads.abandon(owner, key, mark.generation());
			}
		});
	}

	/**
	 * Loads the kinds that can be worked on, and forgets what is in memory of a kind that changed elsewhere: a project
	 * under maintenance, staged rules or a changed retention.
	 */
	private Map<KindKey, KindHead> openKinds() {
		Map<KindKey, KindHead> kinds = new HashMap<>();
		Set<KindKey> existing = new HashSet<>();
		for (KindHead head : heads.load()) {
			existing.add(head.key());
			if (!head.fenced()) {
				kinds.put(head.key(), head);
			}
		}
		for (KindReducer reducer : List.copyOf(reducers.values())) {
			KindKey key = reducer.head().key();
			if (!reducer.head().equals(kinds.get(key))) {
				forget(key);
			}
		}
		followed.retainAll(kinds.keySet());
		attempts.keySet().retainAll(existing);
		publishedAtCleanup.keySet().retainAll(existing);
		plans.keepOnly(existing);
		return kinds;
	}

	/**
	 * Starts following the built kinds that are not followed yet: everything stored after their own cursor is read once,
	 * and a kind with running sessions or with events from after its last pass is opened even without new events, because
	 * time alone changes it.
	 */
	private void joinKinds(Map<KindKey, KindHead> kinds, long watermark, long now) {
		List<KindHead> joining = kinds.values().stream()
			.filter((head) -> head.isBuilt() && !followed.contains(head.key()) && attemptsOf(head.key()).publishAgainAt <= now)
			.toList();
		if (joining.isEmpty()) {
			return;
		}
		Set<Long> running = new HashSet<>(liveSessions.buildsWithSessions());
		Map<KindKey, Long> newestEvents = eventReader.newestEvents(
			joining.stream().mapToLong(KindHead::watermarkMs).min().getAsLong());
		for (KindHead head : joining) {
			KindKey key = head.key();
			try {
				if (running.contains(head.build()) || newestEvents.getOrDefault(key, 0L) > head.watermarkMs()) {
					reducerOf(kinds, key);
				}
				if (catchUp(kinds, head, watermark)) {
					followed.add(key);
				}
			} catch (RuntimeException exception) {
				fail(kinds, key, exception);
			}
		}
	}

	/**
	 * Reads what a kind missed up to the feed cursor. A long backlog is published in steps like that of {@link #follow}.
	 *
	 * @return whether the kind was still the engine's to publish in the end
	 */
	private boolean catchUp(Map<KindKey, KindHead> kinds, KindHead head, long watermark) {
		KindKey key = head.key();
		KindPlan plan = plans.published(head);
		long receivedUntil = 0;
		for (long after = head.ingestCursor(); after < feedCursor;) {
			long upTo = Math.min(after + properties.groupsPerRead(), feedCursor);
			receivedUntil = Math.max(receivedUntil,
				readKind(key, plan, after, upTo, (event) -> reducerOf(kinds, key).add(event)));
			after = upTo;
			if (upTo < feedCursor && !heads.holdLease(owner, properties.leaseLifetime())) {
				forget(key); // it has taken only a part of what it missed
				return false;
			}
			if (upTo < feedCursor && reducers.containsKey(key) && isMemoryFull(List.of(reducers.get(key)))) {
				publish(kinds, List.of(reducers.get(key)), upTo, Math.min(watermark, receivedUntil));
				if (!kinds.containsKey(key)) {
					return false;
				}
			}
		}
		return true;
	}

	/**
	 * @return when the newest of the events was received, 0 without events
	 */
	private long readKind(KindKey key, KindPlan plan, long after, long upTo, Consumer<ActorEvent> consumer) {
		long[] newestReceived = {0};
		eventReader.readGroups(key.projectId(), key.kind(), plan, after, upTo, (event) -> {
			newestReceived[0] = Math.max(newestReceived[0], event.receivedAt());
			consumer.accept(event);
		});
		return newestReceived[0];
	}

	/**
	 * Finds the reducer of a kind, or opens one. A revision is given up first, because an earlier attempt may have left
	 * rows of the next one behind.
	 */
	private KindReducer reducerOf(Map<KindKey, KindHead> kinds, KindKey key) {
		KindReducer known = reducers.get(key);
		if (known != null) {
			return known;
		}
		KindHead before = kinds.get(key);
		KindHead head = before.voidingRevision(before.publishedRevision() + 1);
		if (!heads.replace(owner, List.of(new Replacement(before, head)))[0]) {
			throw new IllegalStateException("The kind changed while it was opened");
		}
		kinds.put(key, head);
		KindReducer reducer = new KindReducer(head, plans.published(head), loader, documentStore);
		reducer.open(eventReader, liveSessions);
		reducers.put(key, reducer);
		return reducer;
	}

	/**
	 * Publishes the stored events up to the frontier. A backlog that does not fit in memory is published in steps, each
	 * closed at the time its newest event was received. A step is as long as memory allows, because every one of them reads
	 * the actors of its late events back.
	 */
	private void follow(Map<KindKey, KindHead> kinds, long frontier, long watermark) {
		long receivedUntil = 0;
		while (feedCursor < frontier) {
			long upTo = Math.min(feedCursor + properties.groupsPerRead(), frontier);
			receivedUntil = Math.max(receivedUntil, readFeed(kinds, upTo));
			feedCursor = upTo;
			if (feedCursor < frontier) {
				if (isMemoryFull(reducers.values())) {
					publish(kinds, List.copyOf(reducers.values()), feedCursor, Math.min(watermark, receivedUntil));
				}
				if (!heads.holdLease(owner, properties.leaseLifetime())) {
					return;
				}
			}
		}
		publish(kinds, List.copyOf(reducers.values()), feedCursor, watermark);
	}

	private boolean isMemoryFull(Collection<KindReducer> reading) {
		return reading.stream().mapToLong(KindReducer::waiting).sum() >= properties.eventsAtOnce();
	}

	private long readFeed(Map<KindKey, KindHead> kinds, long upTo) {
		List<KindPlan> read = new ArrayList<>();
		for (KindKey key : List.copyOf(followed)) {
			try {
				read.add(plans.published(kinds.get(key)));
			} catch (RuntimeException exception) {
				fail(kinds, key, exception);
			}
		}
		if (read.isEmpty()) {
			return 0;
		}
		long[] newestReceived = {0};
		Set<KindKey> touched = new HashSet<>();
		try {
			eventReader.readGroups(feedCursor, upTo, read, (event) -> {
				newestReceived[0] = Math.max(newestReceived[0], event.receivedAt());
				KindKey key = new KindKey(event.projectId(), event.actorKind());
				KindHead head = kinds.get(key);
				if (head == null || !followed.contains(key) || event.group() <= head.ingestCursor()
					|| !plans.published(head).reads(event)) {
					return;
				}
				touched.add(key);
				try {
					reducerOf(kinds, key).add(event);
				} catch (RuntimeException exception) {
					fail(kinds, key, exception);
				}
			});
		} catch (RuntimeException exception) {
			touched.forEach(this::forget); // they may have taken part of the feed, which is read again from its start
			throw exception;
		}
		return newestReceived[0];
	}

	/** Commits what changed in some open kinds: the documents first, then the counts and the kinds that name them. */
	private void publish(Map<KindKey, KindHead> kinds, List<KindReducer> changed, long cursor, long watermark) {
		RecentRows rows = new RecentRows(documentStore);
		List<Publication> publications = new ArrayList<>();
		for (KindReducer reducer : changed) {
			KindHead before = reducer.head();
			try {
				Publication publication = reducer.prepare(Math.max(cursor, before.ingestCursor()),
					Math.max(watermark, before.watermarkMs()), rows);
				if (publication.after().publishedRevision() != before.publishedRevision()
					|| publication.after().watermarkMs() - before.watermarkMs() >= IDLE_COMMIT_MILLIS) {
					publications.add(publication);
				}
			} catch (RuntimeException exception) {
				fail(kinds, before.key(), exception);
			}
		}
		if (publications.isEmpty()) {
			return;
		}
		boolean[] committed;
		try {
			rows.flush();
			committed = publisher.commit(owner, publications);
		} catch (RuntimeException exception) {
			publications.forEach((publication) -> forget(publication.before().key()));
			throw exception;
		}
		for (int index = 0; index < committed.length; index++) {
			KindHead after = publications.get(index).after();
			if (committed[index]) {
				reducers.get(after.key()).committed(after);
				kinds.put(after.key(), after);
				attemptsOf(after.key()).publishFailures = 0;
			} else {
				kinds.remove(after.key());
				forget(after.key());
			}
		}
	}

	private void finishJobs(Map<KindKey, KindHead> kinds, long watermark, long now) {
		for (Map.Entry<KindKey, EngineJob> entry : List.copyOf(jobs.entrySet())) {
			KindKey key = entry.getKey();
			EngineJob job = entry.getValue();
			if (!job.result.isDone()) {
				continue;
			}
			jobs.remove(key);
			KindHead head = kinds.get(key);
			try {
				Built built = resultOf(job);
				if (head == null || head.epoch() != job.kind.epoch() || job.signal.isCancelled()) {
					giveUp(kinds, key, job);
				} else if (job.merged != null) {
					commit(kinds, head, merged(head, job));
				} else {
					activate(kinds, key, job, built, watermark);
				}
			} catch (ExecutionException exception) {
				LOGGER.warn("A {} of actor kind {} of project {} failed and is tried again later",
					job.merged != null ? "compaction" : "rebuild", key.kind(), key.projectId(), exception.getCause());
				attemptsOf(key).jobAgainAt = now + RETRY_MILLIS;
				giveUp(kinds, key, job);
			} catch (RuntimeException exception) {
				giveUp(kinds, key, job);
				fail(kinds, key, exception);
			}
		}
	}

	private static Built resultOf(EngineJob job) throws ExecutionException {
		try {
			return job.result.get();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The engine was interrupted", exception);
		} catch (ExecutionException exception) {
			if (job.signal.isCancelled()) {
				return null;
			}
			throw exception;
		}
	}

	/** Marks what a job wrote as never committed. */
	private void giveUp(Map<KindKey, KindHead> kinds, KindKey key, EngineJob job) {
		heads.abandon(owner, key, job.generation);
		kinds.remove(key);
		forget(key);
	}

	/**
	 * Works out the head after a compaction. The merged documents are those of the revision the compaction started at, so
	 * nothing older can be read from them.
	 */
	private static KindHead merged(KindHead head, EngineJob job) {
		long mergedRevision = job.kind.publishedRevision();
		return head.toBuilder().generation(job.generation).jobGeneration(null)
			.recentGenerations(head.recentGenerations().stream().filter((generation) -> !job.merged.contains(generation)).toList())
			.readableFrom(Math.max(head.readableFrom(), mergedRevision))
			.documentsFloorDay(job.froze ? job.kind.floorDay() : head.documentsFloorDay())
			.voidedRevisions(!job.froze ? head.voidedRevisions()
				: head.voidedRevisions().stream().filter((revision) -> revision > mergedRevision).toList()).build();
	}

	/** Brings a new build up to date and makes it the one that is read and published. */
	private void activate(Map<KindKey, KindHead> kinds, KindKey key, EngineJob job, Built built, long watermark) {
		KindHead before = kinds.get(key);
		KindHead candidate = built.head().toBuilder().publishedRevision(before.publishedRevision())
			.retentionDays(before.retentionDays()).build();
		KindReducer reducer = new KindReducer(candidate, built.plan(), loader, documentStore);
		reducer.open(eventReader, liveSessions);
		RecentRows rows = new RecentRows(documentStore);
		long receivedUntil = 0;
		for (long after = candidate.ingestCursor(); after < feedCursor;) {
			long upTo = Math.min(after + properties.groupsPerRead(), feedCursor);
			receivedUntil = Math.max(receivedUntil, readKind(key, built.plan(), after, upTo, reducer::add));
			after = upTo;
			if (upTo < feedCursor && isMemoryFull(List.of(reducer))) {
				Publication step = reducer.prepare(upTo,
					Math.max(Math.min(watermark, receivedUntil), reducer.head().watermarkMs()), rows);
				rows.flush();
				publisher.writeUnread(step);
				reducer.committed(step.after());
			}
			if (upTo < feedCursor && !heads.holdLease(owner, properties.leaseLifetime())) {
				giveUp(kinds, key, job);
				return;
			}
		}
		KindHead reached = reducer.head();
		Publication prepared = reducer.prepare(Math.max(feedCursor, reached.ingestCursor()),
			Math.max(watermark, reached.watermarkMs()), rows);
		rows.flush();
		long revision = reached.publishedRevision() + 1;
		long historyFrom = before.historyFromMs() != 0 ? before.historyFromMs()
			: prepared.after().watermarkMs() - Duration.ofDays(prepared.after().retentionDays()).toMillis();
		KindHead after = prepared.after().toBuilder().publishedRevision(revision).readableFrom(revision)
			.historyFromMs(historyFrom).build();
		if (!publisher.activate(owner, new Publication(before, after, prepared.counts(), prepared.live()),
			job.rulesRevision)) {
			giveUp(kinds, key, job);
			return;
		}
		forget(key);
		kinds.put(key, after);
		followed.add(key);
		reducer.committed(after);
		reducers.put(key, reducer);
	}

	private void startJobs(Map<KindKey, KindHead> kinds, long now) {
		List<KindHead> waiting = kinds.values().stream()
			.filter((head) -> !jobs.containsKey(head.key()) && attemptsOf(head.key()).jobAgainAt <= now)
			.sorted(Comparator.comparing((KindHead head) -> head.isBuilt() && !head.editPending())).toList();
		StoredSizes stored = null;
		if (now - sizesCheckedAt >= SIZE_CHECK_MILLIS) {
			sizesCheckedAt = now;
			stored = compactor.storedSizes();
		}
		for (KindHead head : waiting) {
			if (jobs.size() >= JOBS_AT_ONCE) {
				return;
			}
			try {
				if (!head.isBuilt() || head.editPending()) {
					startRebuild(kinds, head);
				} else if (head.recentGenerations().size() > 1 || isCompactionDue(head, stored)) {
					startCompaction(kinds, head);
				}
			} catch (RuntimeException exception) {
				fail(kinds, head.key(), exception);
			}
		}
	}

	private static boolean isCompactionDue(KindHead head, StoredSizes stored) {
		return stored != null
			&& (stored.isCompactionDue(head) || head.voidedRevisions().size() > MANY_VOIDED_REVISIONS);
	}

	/**
	 * Starts merging the changed documents of a kind. Changes go to a new generation from here on, so what is merged stays
	 * as it is; an earlier attempt that failed has done that already.
	 */
	private void startCompaction(Map<KindKey, KindHead> kinds, KindHead head) {
		long generation = heads.nextGeneration();
		List<Long> recent = head.recentGenerations();
		boolean freezes = recent.size() == 1;
		List<Long> merged = freezes ? recent : recent.subList(0, recent.size() - 1);
		KindHead marked = head.toBuilder().jobGeneration(generation)
			.recentGenerations(freezes ? Stream.concat(recent.stream(), Stream.of(generation)).toList() : recent).build();
		if (!commit(kinds, head, marked)) {
			return;
		}
		jobs.put(head.key(), new EngineJob(marked, generation, merged, freezes, head.rulesRevision(), new JobSignal(),
			jobRunner.submit(() -> {
				compactor.run(marked, merged, generation);
				return null;
			})));
	}

	private void startRebuild(Map<KindKey, KindHead> kinds, KindHead head) {
		StoredRules rules = heads.rules(head.key());
		if (rules == null) {
			return;
		}
		long build = heads.nextGeneration();
		KindHead marked = head.toBuilder().jobGeneration(build).build();
		if (!commit(kinds, head, marked)) {
			return;
		}
		JobSignal signal = new JobSignal();
		jobs.put(head.key(), new EngineJob(marked, build, null, false, rules.revision(), signal,
			jobRunner.submit(() -> rebuild.run(marked, rules, build, signal))));
	}

	/** Commits a change that touches no session or day. */
	private boolean commit(Map<KindKey, KindHead> kinds, KindHead before, KindHead after) {
		KindKey key = before.key();
		if (!heads.replace(owner, List.of(new Replacement(before, after)))[0]) {
			kinds.remove(key);
			forget(key);
			return false;
		}
		kinds.put(key, after);
		if (reducers.containsKey(key)) {
			reducers.get(key).committed(after);
		}
		return true;
	}

	/**
	 * Tells readers that kinds without news are up to date. One of which the oldest day has expired is opened, so the next
	 * pass takes that day away.
	 */
	private void commitIdleKinds(Map<KindKey, KindHead> kinds, long watermark, long now) {
		if (now - idleCommittedAt < IDLE_COMMIT_MILLIS) {
			return;
		}
		idleCommittedAt = now;
		List<Replacement> replacements = new ArrayList<>();
		for (KindHead head : List.copyOf(kinds.values())) {
			if (!followed.contains(head.key()) || reducers.containsKey(head.key()) || head.watermarkMs() >= watermark) {
				continue;
			}
			if (KindReducer.floorDay(watermark, head.retentionDays()) > head.floorDay()) {
				try {
					reducerOf(kinds, head.key());
				} catch (RuntimeException exception) {
					fail(kinds, head.key(), exception);
				}
			} else {
				replacements.add(new Replacement(head, head.toBuilder()
					.ingestCursor(Math.max(feedCursor, head.ingestCursor())).watermarkMs(watermark).build()));
			}
		}
		boolean[] replaced = heads.replace(owner, replacements);
		for (int index = 0; index < replaced.length; index++) {
			KindHead after = replacements.get(index).after();
			if (replaced[index]) {
				kinds.put(after.key(), after);
			} else {
				kinds.remove(after.key());
				forget(after.key());
			}
		}
	}

	private void cleanUp(Map<KindKey, KindHead> kinds, long now) {
		if (runningCleanup != null && runningCleanup.isDone()) {
			try {
				runningCleanup.get();
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
			} catch (ExecutionException exception) {
				LOGGER.warn("Removing replaced actor data failed and is tried again later", exception.getCause());
			}
			runningCleanup = null;
		}
		if (runningCleanup == null && now - cleanedAt >= properties.readerLifetime().toMillis()) {
			cleanedAt = now;
			for (KindHead head : List.copyOf(kinds.values())) {
				Long published = publishedAtCleanup.put(head.key(), head.publishedRevision());
				if (head.isBuilt() && published != null && published > head.readableFrom()) {
					commit(kinds, head, head.toBuilder().readableFrom(published).build());
				}
			}
			runningCleanup = jobRunner.submit(() -> {
				cleanup.run();
				return null;
			});
		}
	}

	private Attempts attemptsOf(KindKey key) {
		return attempts.computeIfAbsent(key, (newKey) -> new Attempts());
	}

	/** Leaves a kind alone for a while after a failure; what is committed of it stays readable. */
	private void fail(Map<KindKey, KindHead> kinds, KindKey key, RuntimeException exception) {
		Attempts failed = attemptsOf(key);
		failed.publishFailures++;
		failed.publishAgainAt = clock.millis()
			+ Math.min(MOST_BACKOFF_MILLIS, LEAST_BACKOFF_MILLIS << Math.min(failed.publishFailures, 10));
		LOGGER.warn("Publishing actor kind {} of project {} failed and is tried again later", key.kind(), key.projectId(),
			exception);
		kinds.remove(key);
		forget(key);
	}

	private void forget(KindKey key) {
		reducers.remove(key);
		followed.remove(key);
	}
}
