package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog.StoredGroup;
import cc.fascinated.prism.common.exception.ApiException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Stores ingest requests in groups. A request hands over its encoded rows and waits; committer threads collect the
 * requests that arrive together in a single collection window, write each table's rows of the whole group as one
 * ClickHouse insert, and release every request whose rows were written. The many small inserts that concurrent requests
 * would each have made become a few large ones, which cost ClickHouse less per row.
 * <p>
 * The queue is bounded in bytes. A request that cannot get room within the queue timeout is refused with 503
 * {@code server_busy}, so a ClickHouse slower than the load pushes back on clients instead of growing memory.
 * <p>
 * A group is stored in the {@link IngestGroupLog} before it is written, so a crash at any point leaves it there and it is
 * finished when a process starts again. That is why a request is answered as soon as its rows are stored; its group is
 * closed after that, by a thread of its own. Every stored batch is recorded in the {@link IngestLedger}, so a retry
 * stores nothing; a retry that arrives before the first attempt is closed shares its outcome, and one whose first
 * attempt another process left unfinished is refused until it is finished.
 */
@Component
public class IngestCommitter implements SmartLifecycle {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestCommitter.class);
	private static final Duration ABANDONED_CHECK = Duration.ofSeconds(5);
	private static final long LONGEST_QUEUED_NANOS = Duration.ofSeconds(30).toNanos();
	private static final int MOST_FAILED_GROUPS = 32;
	private static final int POLL_MILLIS = 200;

	private final IngestCommitProperties properties;
	private final IngestGroupLog groupLog;
	private final IngestGroupWriter groupWriter;
	private final IngestLedger ledger;
	private final LinkedBlockingQueue<Pending> queue = new LinkedBlockingQueue<>();
	private final Semaphore queueRoom;
	private final ReentrantLock collection = new ReentrantLock();
	private final Map<BatchKey, Attempt> inFlight = new ConcurrentHashMap<>();
	private final LinkedBlockingQueue<Written> written = new LinkedBlockingQueue<>();
	/** The groups that stay in the log because writing or closing them failed. While there are many, no more are added. */
	private final Set<Long> failedGroups = ConcurrentHashMap.newKeySet();
	private final List<Thread> committers = new ArrayList<>();
	private Thread closer;
	private Thread abandonedGroups;
	private volatile boolean accepting;
	private volatile boolean draining;
	private volatile boolean committed;

	public IngestCommitter(IngestCommitProperties properties, IngestGroupLog groupLog, IngestGroupWriter groupWriter,
		IngestLedger ledger) {
		this.properties = properties;
		this.groupLog = groupLog;
		this.groupWriter = groupWriter;
		this.ledger = ledger;
		this.queueRoom = new Semaphore(properties.queueBytes());
	}

	/**
	 * Stores the events of a request and returns when they are stored. A retry of a stored batch stores nothing.
	 *
	 * @param batch the encoded events
	 * @throws ApiException 409 {@code batch_id_reused} when the batch ID was stored with other events
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when the queue has no room in time or every ingest connection is in use
	 */
	public void commit(IngestBatch batch) {
		while (true) {
			Attempt attempt = new Attempt(batch.digest(), new CompletableFuture<>());
			Attempt earlier = inFlight.putIfAbsent(batch.key(), attempt);
			if (earlier == null) {
				enqueue(batch, attempt);
				await(attempt.outcome());
				return;
			}
			try {
				await(earlier.outcome());
			} catch (ApiException failedAttempt) {
				LOGGER.debug("The earlier attempt of the batch failed, trying again: {}", failedAttempt.getCode());
				continue;
			}
			if (earlier.digest() != batch.digest()) {
				throw batchIdReused();
			}
			return;
		}
	}

	private void enqueue(IngestBatch batch, Attempt attempt) {
		int bytes = batch.bytes();
		int permits = Math.min(Math.max(bytes, 1), properties.queueBytes());
		boolean reserved = false;
		try {
			reserved = accepting && queueRoom.tryAcquire(permits, properties.queueTimeout().toMillis(),
				TimeUnit.MILLISECONDS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			inFlight.remove(batch.key(), attempt);
			throw ApiException.serverBusy(exception);
		}
		if (!reserved) {
			inFlight.remove(batch.key(), attempt);
			throw ApiException.serverBusy(null);
		}
		queue.add(new Pending(batch, bytes, permits, System.nanoTime(), attempt));
	}

	private static void await(CompletableFuture<Void> outcome) {
		try {
			outcome.get();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw ApiException.serverBusy(exception);
		} catch (ExecutionException exception) {
			if (exception.getCause() instanceof ApiException failure) {
				throw failure;
			}
			throw new IllegalStateException("Ingest commit failed", exception.getCause());
		}
	}

	/**
	 * @return the encoded bytes that may still join the queue
	 */
	int freeBytes() {
		return queueRoom.availablePermits();
	}

	/**
	 * Finishes what an earlier process left in the commit log, then accepts requests.
	 */
	@Override
	public void start() {
		draining = false;
		committed = false;
		failedGroups.addAll(groupLog.findUnfinished(0));
		finishFailedGroups();
		accepting = true;
		for (int index = 0; index < properties.committers(); index++) {
			committers.add(Thread.ofVirtual().name("ingest-committer-" + index).start(this::run));
		}
		closer = Thread.ofVirtual().name("ingest-closer").start(this::closeWritten);
		abandonedGroups = Thread.ofVirtual().name("ingest-abandoned-groups").start(this::finishAbandonedRepeatedly);
	}

	/**
	 * Refuses new requests and writes the queued ones without waiting for more to join them, giving up after the drain
	 * timeout. Runs after the web server has finished its in-flight requests, so every request that was accepted has
	 * either been answered or is queued here.
	 */
	@Override
	public void stop() {
		accepting = false;
		draining = true;
		long deadline = System.nanoTime() + properties.drainTimeout().toNanos();
		try {
			for (Thread committer : committers) {
				committer.join(Duration.ofNanos(Math.max(deadline - System.nanoTime(), 1)));
			}
			committed = true;
			if (closer != null) {
				closer.join(Duration.ofNanos(Math.max(deadline - System.nanoTime(), 1)));
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
		committed = true;
		committers.clear();
		if (abandonedGroups != null) {
			abandonedGroups.interrupt();
		}
		Pending abandoned;
		while ((abandoned = queue.poll()) != null) {
			finish(abandoned, ApiException.serverBusy(null));
		}
	}

	@Override
	public boolean isRunning() {
		return accepting;
	}

	@Override
	public int getPhase() {
		return SmartLifecycle.DEFAULT_PHASE - 4096;
	}

	private void run() {
		while (true) {
			try {
				List<Pending> group;
				collection.lockInterruptibly();
				try {
					group = collect();
				} finally {
					collection.unlock();
				}
				if (group == null) {
					return;
				}
				commitGroup(group);
			} catch (InterruptedException exception) {
				return;
			}
		}
	}

	/**
	 * Takes the oldest queued request and every request already queued behind it, then waits for more only until the
	 * oldest one has waited its linger. The caller releases the collection lock before any ClickHouse work.
	 *
	 * @return the group, or {@code null} when the committer should stop
	 */
	private List<Pending> collect() throws InterruptedException {
		Pending first = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
		while (first == null) {
			if (draining) {
				return null;
			}
			first = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
		}
		List<Pending> group = new ArrayList<>();
		group.add(first);
		int rows = first.batch().events().size();
		long bytes = first.bytes();
		long deadline = first.enqueuedNanos() + properties.linger().toNanos();
		while (group.size() < properties.maxRequests() && bytes < properties.maxBytes()
			&& rows < properties.maxRows()) {
			long remaining = deadline - System.nanoTime();
			Pending next = draining || remaining <= 0 ? queue.poll() : queue.poll(
				Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(POLL_MILLIS)), TimeUnit.NANOSECONDS);
			if (next == null) {
				if (draining || remaining <= 0) {
					break;
				}
				continue;
			}
			group.add(next);
			bytes += next.bytes();
			rows += next.batch().events().size();
		}
		return group;
	}

	private void commitGroup(List<Pending> group) {
		try {
			write(group);
		} catch (RuntimeException exception) {
			LOGGER.error("Ingest commit group failed unexpectedly", exception);
			ApiException failure = ApiException.serverBusy(exception);
			group.forEach((pending) -> finish(pending, failure));
		}
	}

	/**
	 * Answers the batches that are stored already and stores the rest. A request that has waited too long is refused, so
	 * that a project can be emptied a fixed time after it stopped accepting requests.
	 *
	 * @param queued the requests of the group
	 */
	private void write(List<Pending> queued) {
		long now = System.nanoTime();
		List<Pending> group = new ArrayList<>();
		for (Pending pending : queued) {
			if (now - pending.enqueuedNanos() > LONGEST_QUEUED_NANOS) {
				finish(pending, ApiException.serverBusy(null));
			} else {
				group.add(pending);
			}
		}
		List<BatchKey> keys = group.stream().map((pending) -> pending.batch().key()).toList();
		Set<BatchKey> unfinished;
		Map<BatchKey, Long> stored;
		try {
			unfinished = groupLog.findOpen(keys);
			stored = ledger.lookup(keys);
		} catch (ApiException failure) {
			group.forEach((pending) -> finish(pending, failure));
			return;
		}
		List<Pending> missing = new ArrayList<>();
		for (Pending pending : group) {
			Long digest = stored.get(pending.batch().key());
			if (digest != null) {
				finish(pending, digest == 0 || digest == pending.batch().digest() ? null : batchIdReused());
			} else if (unfinished.contains(pending.batch().key())) {
				finish(pending, ClickHouseFailures.ingestUnavailable(LOGGER, "The batch is part of an unfinished group", null));
			} else {
				missing.add(pending);
			}
		}
		if (!missing.isEmpty()) {
			store(missing);
		}
	}

	/**
	 * Stores requests as one group. When ClickHouse refuses the data of the group, the requests are stored as two smaller
	 * groups, again and again, until the refused request is alone and fails by itself: one request with a row
	 * ClickHouse cannot store never fails the requests that happened to share its window.
	 */
	private void store(List<Pending> members) {
		if (failedGroups.size() >= MOST_FAILED_GROUPS) {
			ApiException failure = ClickHouseFailures.ingestUnavailable(LOGGER, "Too many groups wait to be written", null);
			members.forEach((member) -> finish(member, failure));
			return;
		}
		List<IngestBatch> batches = members.stream().map(Pending::batch).toList();
		StoredGroup group = groupLog.open(batches);
		try {
			groupWriter.write(group);
		} catch (ApiException failure) {
			boolean rejected = ClickHouseFailures.isRejectedData(failure);
			if (rejected) {
				groupLog.close(List.of(group.id()));
			}
			if (rejected && members.size() > 1) {
				int middle = members.size() / 2;
				store(members.subList(0, middle));
				store(members.subList(middle, members.size()));
				return;
			}
			if (!rejected) {
				failedGroups.add(group.id());
			}
			members.forEach((member) -> finish(member, failure));
			return;
		}
		members.forEach((member) -> member.attempt().outcome().complete(null));
		written.add(new Written(group, members));
	}

	/**
	 * Closes the groups the committers have written, all that wait at once, so that no committer waits for it.
	 */
	private void closeWritten() {
		while (true) {
			Written first;
			try {
				first = written.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
			} catch (InterruptedException exception) {
				return;
			}
			if (first != null) {
				List<Written> groups = new ArrayList<>(List.of(first));
				written.drainTo(groups);
				close(groups.stream().map(Written::group).toList());
				groups.forEach((group) -> group.members().forEach((member) -> finish(member, null)));
			} else if (committed) {
				return;
			}
		}
	}

	private void close(List<StoredGroup> groups) {
		try {
			groupWriter.close(groups);
		} catch (RuntimeException exception) {
			List<Long> ids = groups.stream().map(StoredGroup::id).toList();
			LOGGER.warn("Ingest groups {} are stored but could not be closed, they are finished later", ids, exception);
			failedGroups.addAll(ids); // before their requests make room for others
		}
	}

	private static ApiException batchIdReused() {
		return new ApiException(HttpStatus.CONFLICT, "batch_id_reused",
			"This batch_id was already used for different events. Use a new batch_id for new data.");
	}

	private void finishFailedGroups() {
		try {
			for (Long group : failedGroups) {
				groupWriter.finish(group);
				failedGroups.remove(group);
			}
			groupWriter.finishAbandoned();
		} catch (RuntimeException exception) {
			LOGGER.warn("Unfinished ingest groups could not be written yet", exception);
		}
	}

	private void finishAbandonedRepeatedly() {
		while (!draining) {
			try {
				Thread.sleep(ABANDONED_CHECK);
			} catch (InterruptedException exception) {
				return;
			}
			finishFailedGroups();
		}
	}

	/**
	 * Answers a request and frees its room, once however often it is called: when a group fails part of the way, some of
	 * its requests have been answered already.
	 */
	private void finish(Pending pending, ApiException failure) {
		if (!inFlight.remove(pending.batch().key(), pending.attempt())) {
			return;
		}
		queueRoom.release(pending.permits());
		if (failure == null) {
			pending.attempt().outcome().complete(null);
		} else {
			pending.attempt().outcome().completeExceptionally(failure);
		}
	}

	private record Attempt(long digest, CompletableFuture<Void> outcome) {
	}

	private record Written(StoredGroup group, List<Pending> members) {
	}

	private record Pending(IngestBatch batch, int bytes, int permits, long enqueuedNanos, Attempt attempt) {
	}
}
