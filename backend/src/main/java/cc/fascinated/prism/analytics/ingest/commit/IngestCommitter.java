package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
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
 * A failed insert fails only the requests with rows in it. Every request that did get its rows stored is recorded in the
 * {@link IngestLedger}, so a retry stores only what is missing; a retry that arrives while the first attempt is still
 * queued waits for it instead of storing the rows twice.
 */
@Component
public class IngestCommitter implements SmartLifecycle {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestCommitter.class);
	private static final int WRITE_ATTEMPTS = 2;
	private static final String INGEST_UNAVAILABLE = "ingest_unavailable";
	private static final int POLL_MILLIS = 200;

	private final IngestCommitProperties properties;
	private final ClickHouseInserter inserter;
	private final IngestLedger ledger;
	private final LinkedBlockingQueue<Pending> queue = new LinkedBlockingQueue<>();
	private final Semaphore queueRoom;
	private final ReentrantLock collection = new ReentrantLock();
	private final Map<BatchKey, CompletableFuture<Void>> inFlight = new ConcurrentHashMap<>();
	private volatile ExecutorService legExecutor;
	private final List<Thread> committers = new ArrayList<>();
	private volatile boolean accepting;
	private volatile boolean draining;

	public IngestCommitter(IngestCommitProperties properties, ClickHouseInserter inserter, IngestLedger ledger) {
		this.properties = properties;
		this.inserter = inserter;
		this.ledger = ledger;
		this.queueRoom = new Semaphore(properties.queueBytes());
	}

	/**
	 * Stores the rows of a request and returns when they are stored. A retry of a batch stores only the tables the
	 * earlier attempt did not reach.
	 *
	 * @param batch the encoded rows, with at least one row
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when the queue has no room in time or every ingest connection is in use
	 */
	public void commit(IngestBatch batch) {
		if (batch.rows().isEmpty()) {
			return;
		}
		while (true) {
			CompletableFuture<Void> outcome = new CompletableFuture<>();
			CompletableFuture<Void> earlier = inFlight.putIfAbsent(batch.key(), outcome);
			if (earlier == null) {
				enqueue(batch, outcome);
				await(outcome);
				return;
			}
			try {
				await(earlier);
				return;
			} catch (ApiException failedAttempt) {
				LOGGER.debug("The earlier attempt of the batch failed, trying again: {}", failedAttempt.getCode());
			}
		}
	}

	private void enqueue(IngestBatch batch, CompletableFuture<Void> outcome) {
		int bytes = batch.bytes();
		int permits = Math.min(Math.max(bytes, 1), properties.queueBytes());
		boolean reserved = false;
		try {
			reserved = accepting && queueRoom.tryAcquire(permits, properties.queueTimeout().toMillis(),
				TimeUnit.MILLISECONDS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			inFlight.remove(batch.key(), outcome);
			throw ApiException.serverBusy(exception);
		}
		if (!reserved) {
			inFlight.remove(batch.key(), outcome);
			throw ApiException.serverBusy(null);
		}
		queue.add(new Pending(batch, bytes, permits, System.nanoTime(), outcome));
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

	@Override
	public void start() {
		legExecutor = Executors.newVirtualThreadPerTaskExecutor();
		draining = false;
		accepting = true;
		for (int index = 0; index < properties.committers(); index++) {
			committers.add(Thread.ofVirtual().name("ingest-committer-" + index).start(this::run));
		}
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
		for (Thread committer : committers) {
			try {
				committer.join(Duration.ofNanos(Math.max(deadline - System.nanoTime(), 1)));
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		committers.clear();
		Pending abandoned;
		while ((abandoned = queue.poll()) != null) {
			finish(abandoned, ApiException.serverBusy(null));
		}
		legExecutor.shutdown();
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
				Group group;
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
	 * oldest one has waited its linger. After a full linger without work, the first group only takes requests already in
	 * the queue. The caller releases the collection lock before any ClickHouse work.
	 *
	 * @return the group, or {@code null} when the committer should stop
	 */
	private Group collect() throws InterruptedException {
		long idleSince = System.nanoTime();
		long lingerNanos = properties.linger().toNanos();
		Pending first = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
		while (first == null) {
			if (draining) {
				return null;
			}
			first = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
		}
		List<Pending> group = new ArrayList<>();
		group.add(first);
		Map<CommitTable, Integer> rows = new EnumMap<>(CommitTable.class);
		int largestTable = add(first, rows);
		long bytes = first.bytes();
		boolean idle = first.enqueuedNanos() - idleSince >= lingerNanos;
		long deadline = first.enqueuedNanos() + lingerNanos;
		while (group.size() < properties.maxRequests() && bytes < properties.maxBytes()
			&& largestTable < properties.maxRows()) {
			long remaining = deadline - System.nanoTime();
			Pending next = idle || draining || remaining <= 0 ? queue.poll() : queue.poll(
				Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(POLL_MILLIS)), TimeUnit.NANOSECONDS);
			if (next == null) {
				if (idle || draining || remaining <= 0) {
					break;
				}
				continue;
			}
			group.add(next);
			bytes += next.bytes();
			largestTable = Math.max(largestTable, add(next, rows));
		}
		return new Group(group, rows);
	}

	private static int add(Pending pending, Map<CommitTable, Integer> rows) {
		int largestTable = 0;
		for (Map.Entry<CommitTable, EncodedRows> entry : pending.batch().rows().entrySet()) {
			int total = rows.getOrDefault(entry.getKey(), 0) + entry.getValue().rows();
			rows.put(entry.getKey(), total);
			largestTable = Math.max(largestTable, total);
		}
		return largestTable;
	}

	private void commitGroup(Group group) {
		try {
			write(group);
		} catch (RuntimeException exception) {
			LOGGER.error("Ingest commit group failed unexpectedly", exception);
			ApiException failure = ApiException.serverBusy(exception);
			group.requests().forEach((pending) -> finish(pending, failure));
		}
	}

	/**
	 * Writes a group. Events and series go first and together; samples and buckets follow for the requests whose series
	 * are stored, so no sample is ever stored without its series. What each request has stored is tracked per table,
	 * so one table failing fails only the requests with rows in it, and the ledger remembers what the others stored.
	 *
	 * @param collected the requests and the tables they write
	 */
	private void write(Group collected) {
		List<Pending> group = collected.requests();
		Map<BatchKey, Integer> alreadyStored;
		try {
			alreadyStored = ledger.lookup(group.stream().map((pending) -> pending.batch().key()).toList());
		} catch (ApiException failure) {
			group.forEach((pending) -> finish(pending, failure));
			return;
		}
		Map<Pending, Progress> progress = new IdentityHashMap<>();
		for (Pending pending : group) {
			progress.put(pending, new Progress(alreadyStored.getOrDefault(pending.batch().key(), 0)));
		}
		writeLegs(collected, progress, CommitTable.METRIC_SERIES, CommitTable.EVENTS);
		writeLegs(collected, progress, CommitTable.METRIC_BUCKETS, CommitTable.METRIC_SAMPLES);
		recordLedger(group, progress, alreadyStored);
		for (Pending pending : group) {
			finish(pending, progress.get(pending).failure());
		}
	}

	private void writeLegs(Group group, Map<Pending, Progress> progress, CommitTable first, CommitTable second) {
		if (!group.rows().containsKey(first)) {
			if (group.rows().containsKey(second)) {
				writeTable(second, group.requests(), progress);
			}
			return;
		}
		if (!group.rows().containsKey(second)) {
			writeTable(first, group.requests(), progress);
			return;
		}
		CompletableFuture<Void> parallel = CompletableFuture.runAsync(
			() -> writeTable(first, group.requests(), progress), legExecutor);
		writeTable(second, group.requests(), progress);
		parallel.join();
	}

	private void writeTable(CommitTable table, List<Pending> group, Map<Pending, Progress> progress) {
		List<Pending> members = new ArrayList<>();
		for (Pending pending : group) {
			if (pending.batch().rows().containsKey(table) && progress.get(pending).needs(table)) {
				members.add(pending);
			}
		}
		if (!members.isEmpty()) {
			writeMembers(table, members, progress);
		}
	}

	/**
	 * Writes the rows of the members as one insert. When ClickHouse refuses the data of a merged insert, the members are
	 * written in two halves, again and again, until the refused request is alone and fails by itself: one request with
	 * a row ClickHouse cannot store never fails the requests that happened to share its window.
	 */
	private void writeMembers(CommitTable table, List<Pending> members, Map<Pending, Progress> progress) {
		List<EncodedRows> chunks = new ArrayList<>();
		StringBuilder tokenSource = new StringBuilder(table.tableName());
		for (Pending member : members) {
			chunks.add(member.batch().rows().get(table));
			tokenSource.append(':').append(member.batch().key().high()).append('.').append(member.batch().key().low());
		}
		try {
			insert(table, chunks, HashUtils.sha256Hex(tokenSource.toString()));
			members.forEach((member) -> progress.get(member).markStored(table));
		} catch (ApiException failure) {
			if (members.size() > 1 && ClickHouseFailures.isRejectedData(failure)) {
				int middle = members.size() / 2;
				writeMembers(table, members.subList(0, middle), progress);
				writeMembers(table, members.subList(middle, members.size()), progress);
				return;
			}
			members.forEach((member) -> progress.get(member).fail(failure));
		}
	}

	private void insert(CommitTable table, List<EncodedRows> chunks, String token) {
		for (int attempt = 1; ; attempt++) {
			try {
				inserter.insertGroup(table.tableName(), table.format(), table.columns(), chunks, token);
				return;
			} catch (ApiException failure) {
				if (attempt == WRITE_ATTEMPTS || !INGEST_UNAVAILABLE.equals(failure.getCode())
					|| ClickHouseFailures.isRejectedData(failure)) {
					throw failure;
				}
				LOGGER.warn("Insert into {} failed, trying once more", table.tableName());
			}
		}
	}

	/**
	 * Records what the group stored. A failure here does not fail the requests whose rows are stored: the rows are safe
	 * and a retry would at worst store them again, which is better than telling the client they were lost.
	 */
	private void recordLedger(List<Pending> group, Map<Pending, Progress> progress, Map<BatchKey, Integer> alreadyStored) {
		Map<BatchKey, Integer> gained = new HashMap<>();
		for (Pending pending : group) {
			int newBits = progress.get(pending).stored() & ~alreadyStored.getOrDefault(pending.batch().key(), 0);
			if (newBits != 0) {
				gained.put(pending.batch().key(), newBits);
			}
		}
		if (gained.isEmpty()) {
			return;
		}
		for (int attempt = 1; attempt <= WRITE_ATTEMPTS; attempt++) {
			try {
				ledger.record(gained);
				return;
			} catch (ApiException failure) {
				LOGGER.warn("Recording {} stored ingest batches failed (attempt {})", gained.size(), attempt);
			}
		}
	}

	private void finish(Pending pending, ApiException failure) {
		inFlight.remove(pending.batch().key(), pending.outcome());
		queueRoom.release(pending.permits());
		if (failure == null) {
			pending.outcome().complete(null);
		} else {
			pending.outcome().completeExceptionally(failure);
		}
	}

	private record Group(List<Pending> requests, Map<CommitTable, Integer> rows) {
	}

	private record Pending(IngestBatch batch, int bytes, int permits, long enqueuedNanos, CompletableFuture<Void> outcome) {
	}

	private static final class Progress {

		private int stored;
		private ApiException failure;

		private Progress(int stored) {
			this.stored = stored;
		}

		private synchronized boolean needs(CommitTable table) {
			return (stored & table.bit()) == 0 && !(table.followsSeries() && failure != null);
		}

		private synchronized void markStored(CommitTable table) {
			stored |= table.bit();
		}

		private synchronized void fail(ApiException exception) {
			failure = exception;
		}

		private synchronized int stored() {
			return stored;
		}

		private synchronized ApiException failure() {
			return failure;
		}
	}
}
