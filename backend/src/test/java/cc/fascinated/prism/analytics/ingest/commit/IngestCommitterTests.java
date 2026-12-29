package cc.fascinated.prism.analytics.ingest.commit;

import static cc.fascinated.prism.support.Problems.assertApiError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.ingest.clickhouse.EncodedEvents;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Commits through the real ClickHouse, because grouping, failure isolation and replays are only visible in what the
 * tables end up holding.
 */
@Timeout(60)
class IngestCommitterTests extends IntegrationTestBase {

	private static final Instant NOW = Instant.now();

	@Autowired
	private ClickHouseInserter inserter;
	@Autowired
	private IngestLedger ledger;
	@Autowired
	private IngestGroupLog groupLog;
	@Autowired
	private IngestGroupWriter groupWriter;
	@Autowired
	private Client clickHouse;
	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void requestsThatArriveTogetherShareOneInsertAndEachKeepsItsOwnRows() throws Exception {
		IngestCommitter committer = committer(8, Duration.ofSeconds(10), 1 << 26);
		List<UUID> projects = new ArrayList<>();
		List<CompletableFuture<Void>> commits = new ArrayList<>();
		for (int index = 0; index < 8; index++) {
			UUID projectId = UUID.randomUUID();
			projects.add(projectId);
			IngestBatch batch = eventsBatch(projectId, UUID.randomUUID(), index + 1);
			commits.add(CompletableFuture.runAsync(() -> committer.commit(batch)));
		}
		for (CompletableFuture<Void> commit : commits) {
			commit.get();
		}
		committer.stop();

		for (int index = 0; index < 8; index++) {
			assertThat(eventCount(projects.get(index))).isEqualTo(index + 1);
		}
		assertThat(distinctParts(projects)).as("one insert wrote every request").isEqualTo(1);
	}

	@Test
	void aRetriedBatchIsStoredAndCountedOnceHoweverItIsGrouped() throws Exception {
		IngestCommitter committer = committer(1, Duration.ofMillis(1), 1 << 26);
		UUID projectId = UUID.randomUUID();
		UUID batchId = UUID.randomUUID();
		committer.commit(eventsBatch(projectId, batchId, 4));

		IngestCommitter regrouped = committer(2, Duration.ofSeconds(10), 1 << 26);
		CompletableFuture<Void> retry = CompletableFuture.runAsync(
			() -> regrouped.commit(eventsBatch(projectId, batchId, 4)));
		regrouped.commit(eventsBatch(UUID.randomUUID(), UUID.randomUUID(), 1));
		retry.get();
		committer.stop();
		regrouped.stop();

		assertThat(eventCount(projectId)).isEqualTo(4);
		assertThat(clickHouse.queryAll("SELECT sum(event_count) AS total FROM events_hourly WHERE project_id = '"
			+ projectId + "'").get(0).getLong("total")).isEqualTo(4);
	}

	@Test
	void aFullQueueRefusesWithServerBusyInsteadOfWaitingForever() throws Exception {
		IngestCommitter committer = new IngestCommitter(new IngestCommitProperties(10_000, 1 << 24, 1000,
			Duration.ofSeconds(1), 1000, Duration.ofMillis(50), 1, Duration.ofSeconds(5)), groupLog, groupWriter, ledger);
		committer.start();
		FutureTask<Void> first = new FutureTask<>(
			() -> committer.commit(eventsBatch(UUID.randomUUID(), UUID.randomUUID(), 40)), null);
		awaitQueued(Thread.ofPlatform().start(first));

		assertApiError(() -> committer.commit(eventsBatch(UUID.randomUUID(), UUID.randomUUID(), 1)), "server_busy");

		first.get();
		committer.stop();
	}

	@Test
	void shuttingDownWritesTheQueuedRequestsAndRefusesNewOnes() throws Exception {
		IngestCommitter committer = committer(1000, Duration.ofSeconds(60), 1 << 26);
		UUID projectId = UUID.randomUUID();
		FutureTask<Void> queued = new FutureTask<>(() -> committer.commit(eventsBatch(projectId, UUID.randomUUID(), 5)), null);
		awaitQueued(Thread.ofPlatform().start(queued));

		committer.stop();
		queued.get();

		assertThat(eventCount(projectId)).isEqualTo(5);
		assertApiError(() -> committer.commit(eventsBatch(UUID.randomUUID(), UUID.randomUUID(), 1)), "server_busy");
	}

	@Test
	void regressionARequestClickHouseRefusesDoesNotFailTheRequestsSharingItsInsert() throws Exception {
		IngestCommitter committer = committer(3, Duration.ofSeconds(10), 1 << 26);
		UUID projectId = UUID.randomUUID();
		CompletableFuture<Void> firstGood = CompletableFuture.runAsync(
			() -> committer.commit(eventsBatch(projectId, UUID.randomUUID(), 1)));
		CompletableFuture<Void> poison = CompletableFuture.runAsync(
			() -> committer.commit(poisonBatch(projectId, UUID.randomUUID())));
		CompletableFuture<Void> secondGood = CompletableFuture.runAsync(
			() -> committer.commit(eventsBatch(projectId, UUID.randomUUID(), 1)));
		firstGood.get();
		secondGood.get();
		assertThatThrownBy(poison::get).isInstanceOf(ExecutionException.class).hasCauseInstanceOf(ApiException.class);
		committer.stop();

		assertThat(eventCount(projectId)).isEqualTo(2);
	}

	@Test
	void aGroupACrashLeftInTheLogIsStoredOnceWhetherOrNotItsRowsHadArrived() {
		UUID neverWritten = UUID.randomUUID();
		UUID written = UUID.randomUUID();
		IngestBatch unwrittenBatch = eventsBatch(neverWritten, UUID.randomUUID(), 3);
		IngestBatch writtenBatch = eventsBatch(written, UUID.randomUUID(), 4);
		IngestGroupLog.StoredGroup unwrittenGroup = groupLog.open(List.of(unwrittenBatch));
		IngestGroupLog.StoredGroup writtenGroup = groupLog.open(List.of(writtenBatch));
		inserter.insertGroup("events", EventWriter.COLUMNS, new EncodedRows(writtenGroup.payload(),
			writtenGroup.payload().length, writtenGroup.rows()), "group-" + writtenGroup.id());
		assertThat(groupLog.frontier().group()).as("rows of an unfinished group are not final").isLessThan(unwrittenGroup.id());

		IngestCommitter restarted = committer(1, Duration.ofMillis(1), 1 << 26);
		restarted.commit(eventsBatch(written, UUID.randomUUID(), 1));
		restarted.commit(writtenBatch);
		restarted.commit(unwrittenBatch);
		restarted.stop();

		assertThat(eventCount(neverWritten)).isEqualTo(3);
		assertThat(eventCount(written)).isEqualTo(5);
		assertThat(groupLog.frontier().group()).isGreaterThan(writtenGroup.id());
	}

	@Test
	void aBatchWhoseGroupIsUnfinishedIsRefusedInsteadOfStoredTwice() {
		IngestCommitter committer = committer(1, Duration.ofMillis(1), 1 << 26);
		UUID projectId = UUID.randomUUID();
		IngestBatch batch = eventsBatch(projectId, UUID.randomUUID(), 2);
		IngestGroupLog.StoredGroup group = groupLog.open(List.of(batch));

		assertApiError(() -> committer.commit(batch), "ingest_unavailable");
		groupWriter.write(group);
		groupWriter.close(List.of(group));
		committer.commit(batch);
		committer.stop();

		assertThat(eventCount(projectId)).isEqualTo(2);
	}

	@Test
	void aBatchIdReusedForOtherEventsIsAConflictAndLeavesTheFirstEventsAlone() {
		IngestCommitter committer = committer(1, Duration.ofMillis(1), 1 << 26);
		UUID projectId = UUID.randomUUID();
		UUID batchId = UUID.randomUUID();
		committer.commit(eventsBatch(projectId, batchId, 2));

		assertApiError(() -> committer.commit(eventsBatch(projectId, batchId, 3)), "batch_id_reused");
		committer.stop();

		assertThat(eventCount(projectId)).isEqualTo(2);
	}

	@Test
	void regressionAGroupThatFailsPartOfTheWayFreesTheRoomOfEachRequestOnce() throws Exception {
		int queueBytes = 1 << 20;
		UUID projectId = UUID.randomUUID();
		IngestBatch stored = eventsBatch(projectId, UUID.randomUUID(), 1);
		IngestCommitter earlier = committer(1, Duration.ofMillis(1), queueBytes);
		earlier.commit(stored);
		earlier.stop();
		IngestCommitter committer = committer(3, Duration.ofSeconds(10), queueBytes, new IngestGroupLog(jdbcTemplate,
			transactionManager) {

			@Override
			public StoredGroup open(List<IngestBatch> batches) {
				throw new IllegalStateException("simulated failure of the log");
			}
		}, groupWriter);
		int room = committer.freeBytes();
		CompletableFuture<Void> known = CompletableFuture.runAsync(() -> committer.commit(stored));
		CompletableFuture<Void> first = CompletableFuture.runAsync(
			() -> committer.commit(eventsBatch(projectId, UUID.randomUUID(), 2)));
		CompletableFuture<Void> second = CompletableFuture.runAsync(
			() -> committer.commit(eventsBatch(projectId, UUID.randomUUID(), 3)));

		known.get();
		assertThatThrownBy(first::get).hasCauseInstanceOf(ApiException.class);
		assertThatThrownBy(second::get).hasCauseInstanceOf(ApiException.class);
		assertThat(committer.freeBytes()).isEqualTo(room);
		committer.stop();
	}

	@Test
	void regressionTheLogStopsGrowingWhileClickHouseRefusesInserts() {
		AtomicBoolean readOnly = new AtomicBoolean(true);
		IngestCommitter committer = committer(1, Duration.ofMillis(1), 1 << 26, groupLog,
			new IngestGroupWriter(inserter, ledger, groupLog) {

				@Override
				public void write(IngestGroupLog.StoredGroup group) {
					if (readOnly.get()) {
						throw ClickHouseFailures.serviceUnavailable("ingest_unavailable", "read-only", null);
					}
					super.write(group);
				}
			});
		long before = openGroups();
		UUID projectId = UUID.randomUUID();
		List<IngestBatch> refused = new ArrayList<>();
		for (int index = 0; index < 60; index++) {
			IngestBatch batch = eventsBatch(projectId, UUID.randomUUID(), 1);
			refused.add(batch);
			assertApiError(() -> committer.commit(batch), "ingest_unavailable");
		}
		assertThat(openGroups() - before).as("a cap on what the log holds").isLessThan(refused.size());

		readOnly.set(false);
		committer.stop();
		IngestCommitter recovered = committer(1, Duration.ofMillis(1), 1 << 26);
		refused.forEach(recovered::commit);
		recovered.stop();
		assertThat(eventCount(projectId)).isEqualTo(refused.size());
	}

	@Test
	void regressionTheLogStopsGrowingWhileStoredGroupsCannotBeClosed() {
		AtomicBoolean broken = new AtomicBoolean(true);
		IngestLedger brokenLedger = new IngestLedger(clickHouse, inserter) {

			@Override
			public void record(List<IngestGroupLog.StoredGroup> groups) {
				if (broken.get()) {
					throw ClickHouseFailures.serviceUnavailable("ingest_unavailable", "ingest_batches is broken", null);
				}
				super.record(groups);
			}
		};
		int oneRequest = 1; // a request takes all the room there is, so the next one waits until its group was closed or failed to
		IngestCommitter committer = committer(1, Duration.ofMillis(1), oneRequest, groupLog,
			new IngestGroupWriter(inserter, brokenLedger, groupLog));
		long before = openGroups();
		UUID projectId = UUID.randomUUID();
		int stored = 0;
		ApiException refusal = null;
		while (refusal == null && stored < 100) {
			try {
				committer.commit(eventsBatch(projectId, UUID.randomUUID(), 1));
				stored++;
			} catch (ApiException failure) {
				refusal = failure;
			}
		}
		assertThat(refusal).as("a cap on what the log holds").isNotNull();
		assertThat(openGroups() - before).isEqualTo(stored);

		committer.stop();
		broken.set(false);
		committer(1, Duration.ofMillis(1), 1 << 26).stop();
		assertThat(openGroups()).isZero();
		assertThat(eventCount(projectId)).isEqualTo(stored);
	}

	private long openGroups() {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM ingest_groups", Long.class);
	}

	/**
	 * Waits until a commit thread has parked on its outcome. A commit parks only after its request is in the queue, so
	 * the test knows the request holds its room. The deadline turns a commit that never queues into a failure, not a hang.
	 *
	 * @param commitThread the thread running the commit
	 */
	private static void awaitQueued(Thread commitThread) {
		long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (commitThread.isAlive() && commitThread.getState() != Thread.State.WAITING) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("The commit never reached the queue");
			}
			Thread.onSpinWait();
		}
	}

	private IngestCommitter committer(int maxRequests, Duration linger, int queueBytes) {
		return committer(maxRequests, linger, queueBytes, groupLog, groupWriter);
	}

	private IngestCommitter committer(int maxRequests, Duration linger, int queueBytes, IngestGroupLog groupLog,
		IngestGroupWriter groupWriter) {
		IngestCommitter committer = new IngestCommitter(new IngestCommitProperties(10_000, 1 << 24, maxRequests, linger,
			queueBytes, Duration.ofSeconds(2), 2, Duration.ofSeconds(10)), groupLog, groupWriter, ledger);
		committer.start();
		return committer;
	}

	private static IngestBatch eventsBatch(UUID projectId, UUID batchId, int events) {
		List<ValidatedEvent> validated = new ArrayList<>();
		for (int index = 0; index < events; index++) {
			validated.add(new ValidatedEvent("commit.test", NOW.plusMillis(index), null, "generic", "",
				new LinkedHashMap<>()));
		}
		return IngestBatch.of(BatchKey.of(projectId, batchId), events, projectId, 30, NOW, validated);
	}

	private static IngestBatch poisonBatch(UUID projectId, UUID batchId) {
		byte[] body = new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 1, 2, 3};
		return new IngestBatch(BatchKey.of(projectId, batchId), 1, projectId, NOW, List.of(),
			new EncodedEvents(new EncodedRows(body, body.length, 1), new int[] {0}));
	}

	private long eventCount(UUID projectId) {
		return clickHouse.queryAll("SELECT count() AS total FROM events WHERE project_id = '" + projectId + "'").get(0)
			.getLong("total");
	}

	private long distinctParts(List<UUID> projects) {
		String ids = projects.stream().map((projectId) -> "'" + projectId + "'").reduce((left, right) -> left + "," + right)
			.orElseThrow();
		return clickHouse.queryAll("SELECT uniqExact(_part) AS parts FROM events WHERE project_id IN (" + ids + ")").get(0)
			.getLong("parts");
	}
}
