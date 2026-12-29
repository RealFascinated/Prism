package cc.fascinated.prism.analytics.clickhouse.rebuild;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupWriter;
import cc.fascinated.prism.analytics.ingest.service.KnownSeriesCache;
import cc.fascinated.prism.common.persistence.AdvisoryLocks;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Rebuilds a populated database in the shape of an installation that was never rebuilt, against the real Postgres state
 * and a real ClickHouse server.
 */
class EventsRebuildTests extends IntegrationTestBase {

	private static final String COLUMNS = "project_id, event_name, timestamp, received_at, value, actor_id, actor_kind, "
		+ "retention_days, properties";

	@Autowired
	private EventsRebuildRepository repository;

	@Autowired
	private IngestGroupWriter ingestGroupWriter;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private ClickHouseTestDatabase database;
	private Client client;
	private EventsRebuildService service;
	private EventsRebuildGate gate;
	private BlockingLocks blockingLocks;
	private final ExecutorService copier = Executors.newSingleThreadExecutor();
	private final UUID projectId = UUID.randomUUID();

	@BeforeEach
	void createOldShapeDatabase() {
		jdbcTemplate.update("UPDATE events_rebuild SET phase = 'PENDING', copied_until = NULL, slice_open = FALSE, "
			+ "ingest_paused = FALSE, paused_at = NULL, switch_step = 0, switched_at = NULL");
		database = ClickHouseTestDatabase.migratedBeforeSwap(CLICKHOUSE);
		client = database.client();
		insertHistory();
		gate = new EventsRebuildGate(repository::phase, repository::isIngestPaused);
		service = newService(new AdvisoryLocks(jdbcTemplate));
	}

	@AfterEach
	void restoreFinishedState() {
		if (blockingLocks != null) {
			blockingLocks.releaseCopy.countDown();
		}
		copier.shutdownNow();
		jdbcTemplate.update("UPDATE events_rebuild SET phase = 'DONE', slice_open = FALSE, ingest_paused = FALSE");
		database.close();
	}

	@Test
	void rebuildKeepsEveryRowIncludingOnesWrittenDuringTheCopyAndTheViewsKeepFeeding() {
		Map<String, String> expected = null;
		boolean pausedWhileSwitching = false;
		while (service.runNextUnit()) {
			EventsRebuildPhase phase = repository.phase();
			if (phase == EventsRebuildPhase.COPYING && expected == null) {
				assertThatThrownBy(() -> gate.runMutation(() -> {})).isInstanceOf(IllegalStateException.class);
				insertLiveRows();
				expected = snapshot("events");
			}
			pausedWhileSwitching |= phase == EventsRebuildPhase.SWITCHING && repository.isIngestPaused();
		}

		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(pausedWhileSwitching).isTrue();
		assertThat(repository.isIngestPaused()).isFalse();
		assertThat(EventsTableSwitch.hasTargetShape(client, "events")).isTrue();
		assertThat(EventsTableSwitch.tableExists(client, "events_old")).isFalse();
		assertThat(EventsTableSwitch.tableExists(client, "events_v2")).isFalse();
		assertThat(snapshot("events")).isEqualTo(expected);

		long hourlyBefore = count("SELECT sum(event_count) AS total FROM events_hourly");
		insertNewEvent();
		insertNewEvent(); // as a group that is finished from the log after its rows were stored
		assertThat(count("SELECT sum(event_count) AS total FROM events_hourly")).isEqualTo(hourlyBefore + 1);
		assertThat(count("SELECT count() AS total FROM events WHERE event_name = 'after'")).isEqualTo(1);
	}

	@Test
	void regressionCutShortSliceIsDiscardedInsteadOfCopiedTwice() {
		while (repository.phase() == EventsRebuildPhase.PENDING) {
			service.runNextUnit();
		}
		client.execute("INSERT INTO events_v2 (" + COLUMNS + ") SELECT " + COLUMNS + " FROM events LIMIT 50").join();
		jdbcTemplate.update("UPDATE events_rebuild SET slice_open = TRUE");
		Map<String, String> expected = snapshot("events");

		runToCompletion();

		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(snapshot("events")).isEqualTo(expected);
	}

	@Test
	void regressionSecondRunWhileAnotherHoldsTheLockChangesNothing() throws Exception {
		blockingLocks = new BlockingLocks(jdbcTemplate);
		service = newService(blockingLocks);
		Map<String, String> expected = snapshot("events");
		assertThat(service.runNextUnit()).isTrue();
		Future<Boolean> firstRun = copier.submit(service::runNextUnit);
		blockingLocks.copyStarted.await();
		Map<String, Object> rowBefore = rebuildRow();
		Map<String, String> rebuiltBefore = snapshot("events_v2");

		assertThat(service.runNextUnit()).isFalse();

		assertThat(rebuildRow()).isEqualTo(rowBefore);
		assertThat(snapshot("events_v2")).isEqualTo(rebuiltBefore);
		blockingLocks.releaseCopy.countDown();
		assertThat(firstRun.get()).isTrue();
		runToCompletion();
		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(snapshot("events")).isEqualTo(expected);
	}

	@Test
	void regressionRunThatLostItsLockCannotRecordTheSliceAndTheNextRunCopiesEveryRowOnce() throws Exception {
		blockingLocks = new BlockingLocks(jdbcTemplate);
		service = newService(blockingLocks);
		Map<String, String> expected = snapshot("events");
		assertThat(service.runNextUnit()).isTrue();
		Object copiedUntilBefore = rebuildRow().get("copied_until");
		Future<Boolean> copying = copier.submit(service::runNextUnit);
		blockingLocks.copyStarted.await();

		assertThat(jdbcTemplate.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, blockingLocks.backendPid))
			.isTrue();
		blockingLocks.releaseCopy.countDown();

		assertThatThrownBy(copying::get).isInstanceOf(ExecutionException.class);
		Map<String, Object> row = rebuildRow();
		assertThat(row.get("copied_until")).isEqualTo(copiedUntilBefore);
		assertThat(row.get("slice_open")).isEqualTo(true);
		assertThat(count("SELECT count() AS total FROM events_v2")).isPositive();

		runToCompletion();
		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(snapshot("events")).isEqualTo(expected);
	}

	@Test
	void regressionVerifyMismatchIsKeptAsVerifyFailedAndReported() {
		boolean moreWork = true;
		while (moreWork && repository.phase() != EventsRebuildPhase.VERIFYING) {
			moreWork = service.runNextUnit();
		}
		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.VERIFYING);
		client.execute("INSERT INTO events_old (" + COLUMNS + ") VALUES ('" + projectId + "', 'extra', now64(3), "
			+ "now64(3) - toIntervalHour(1), 1, 'extra', 'generic', 90, '{}')").join();

		assertThatThrownBy(service::runNextUnit).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("differs");

		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.VERIFY_FAILED);
		assertThat(EventsTableSwitch.tableExists(client, "events_old")).isTrue();
		assertThat(service.runNextUnit()).isFalse();
	}

	@Test
	void rebuiltTableKeepsTheRetentionAndPurgeBehaviour() {
		runToCompletion();

		client.execute("OPTIMIZE TABLE events FINAL").join();
		assertThat(count("SELECT count() AS total FROM events WHERE retention_days = 1")).isZero();

		new ProjectEventMaintenance(client, new ClickHouseMutations(client), gate,
			new KnownSeriesCache()).deleteProjectRows(projectId);
		assertThat(count("SELECT count() AS total FROM events")).isZero();
	}

	private EventsRebuildService newService(AdvisoryLocks advisoryLocks) {
		return new EventsRebuildService(client, new ClickHouseMutations(client), repository, ingestGroupWriter,
			advisoryLocks, transactionManager, new EventsRebuildProperties(true, Duration.ofSeconds(1), Duration.ofMillis(200),
				Duration.ofDays(1), Duration.ofMinutes(1), 2, 2_000_000_000L, 300, Duration.ofMinutes(5)), Clock.systemUTC());
	}

	private void runToCompletion() {
		boolean moreWork = true;
		while (moreWork) {
			moreWork = service.runNextUnit();
		}
	}

	private void insertHistory() {
		client.execute("INSERT INTO events (" + COLUMNS + ") SELECT '" + projectId + "', "
			+ "['view', 'click', 'buy'][number % 3 + 1], now64(3) - toIntervalMinute(number * 3), "
			+ "now64(3) - toIntervalMinute(number * 3), if(number % 5 = 0, NULL, toFloat64(number)), "
			+ "toString(number % 40), 'generic', 90, CAST(concat('{\"n\":', toString(number), '}') AS JSON) "
			+ "FROM numbers(2000)").join();
		client.execute("INSERT INTO events (" + COLUMNS + ") VALUES ('" + projectId + "', 'expired', now64(3) - "
			+ "toIntervalDay(3), now64(3) - toIntervalDay(3), 1, 'old', 'generic', 1, '{}')").join();
	}

	private void insertLiveRows() {
		client.execute("INSERT INTO events (" + COLUMNS + ") SELECT '" + projectId + "', 'live', now64(3), now64(3), "
			+ "toFloat64(number), 'live', 'generic', 90, '{}' FROM numbers(5)").join();
	}

	private void insertNewEvent() {
		client.execute("INSERT INTO events (" + COLUMNS + ") SETTINGS insert_deduplication_token = 'group-1', "
			+ "deduplicate_blocks_in_dependent_materialized_views = 1 VALUES ('" + projectId + "', 'after', now64(3), now64(3), "
			+ "1, 'late', 'generic', 90, '{}')").join();
	}

	private Map<String, Object> rebuildRow() {
		return jdbcTemplate.queryForMap("SELECT phase, copied_until, slice_open, switch_step, ingest_paused, paused_at, "
			+ "switched_at FROM events_rebuild");
	}

	private Map<String, String> snapshot(String table) {
		var row = client.queryAll("SELECT count() AS total, toString(coalesce(sum(cityHash64(project_id, event_name, timestamp, "
			+ "received_at, value, actor_id, actor_kind, retention_days, toJSONString(properties))), 0)) AS hash FROM " + table)
			.getFirst();
		return Map.of("total", row.getString("total"), "hash", row.getString("hash"));
	}

	private long count(String sql) {
		return client.queryAll(sql).getFirst().getLong("total");
	}

	/**
	 * Lets a test stop a copy right before its first INSERT, after the lock has been confirmed, and read the connection
	 * that holds the lock. The second check of a fresh slice is the one before its INSERT.
	 */
	private static final class BlockingLocks extends AdvisoryLocks {

		private final JdbcTemplate jdbcTemplate;
		private final AtomicInteger confirmations = new AtomicInteger();
		private final CountDownLatch copyStarted = new CountDownLatch(1);
		private final CountDownLatch releaseCopy = new CountDownLatch(1);
		private volatile int backendPid;

		BlockingLocks(JdbcTemplate jdbcTemplate) {
			super(jdbcTemplate);
			this.jdbcTemplate = jdbcTemplate;
		}

		@Override
		public void confirmHeld() {
			super.confirmHeld();
			if (confirmations.incrementAndGet() == 2) {
				backendPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
				copyStarted.countDown();
				awaitRelease();
			}
		}

		private void awaitRelease() {
			try {
				releaseCopy.await();
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(exception);
			}
		}
	}
}
