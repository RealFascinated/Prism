package cc.fascinated.prism.analytics.ingest.commit;

import static cc.fascinated.prism.support.Problems.assertApiError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;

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
	private Client clickHouse;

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
			Duration.ofSeconds(1), 1000, Duration.ofMillis(50), 1, Duration.ofSeconds(5)), inserter, ledger);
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
		IngestCommitter committer = new IngestCommitter(new IngestCommitProperties(10_000, 1 << 24, maxRequests, linger,
			queueBytes, Duration.ofSeconds(2), 2, Duration.ofSeconds(10)), inserter, ledger);
		committer.start();
		return committer;
	}

	private static IngestBatch eventsBatch(UUID projectId, UUID batchId, int events) {
		List<ValidatedEvent> validated = new ArrayList<>();
		for (int index = 0; index < events; index++) {
			validated.add(new ValidatedEvent("commit.test", NOW.plusMillis(index), null, "generic", "",
				new LinkedHashMap<>()));
		}
		return IngestBatch.of(BatchKey.of(projectId, batchId)).with(CommitTable.EVENTS,
			EventWriter.encode(projectId, 30, NOW, validated));
	}

	private static IngestBatch poisonBatch(UUID projectId, UUID batchId) {
		byte[] body = new byte[] {1, 2, 3};
		return IngestBatch.of(BatchKey.of(projectId, batchId)).with(CommitTable.EVENTS,
			new EncodedRows(body, body.length, 1));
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
