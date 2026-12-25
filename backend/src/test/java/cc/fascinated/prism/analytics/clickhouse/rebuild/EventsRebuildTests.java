package cc.fascinated.prism.analytics.clickhouse.rebuild;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.analytics.ingest.service.KnownSeriesCache;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Rebuilds a populated database in the shape of an installation that was never rebuilt, against the real Postgres state
 * and a real ClickHouse server.
 */
class EventsRebuildTests extends IntegrationTestBase {

	private static final String COLUMNS = "project_id, event_name, timestamp, received_at, value, actor_id, actor_kind, "
		+ "retention_days, properties";
	private static final String ALL_ROWS = "SELECT count() AS total, toString(sum(cityHash64(project_id, event_name, "
		+ "timestamp, received_at, value, actor_id, actor_kind, retention_days, toJSONString(properties)))) AS hash "
		+ "FROM events";

	@Autowired
	private EventsRebuildRepository repository;

	private ClickHouseTestDatabase database;
	private Client client;
	private EventsRebuildService service;
	private EventsRebuildGate gate;
	private final UUID projectId = UUID.randomUUID();

	@BeforeEach
	void createOldShapeDatabase() {
		jdbcTemplate.update("UPDATE events_rebuild SET phase = 'PENDING', copied_until = NULL, slice_open = FALSE, "
			+ "ingest_paused = FALSE, paused_at = NULL, switch_step = 0, switched_at = NULL");
		database = ClickHouseTestDatabase.migratedBeforeSwap(CLICKHOUSE);
		client = database.client();
		insertHistory();
		gate = new EventsRebuildGate(repository::phase, repository::isIngestPaused);
		service = new EventsRebuildService(client, new ClickHouseMutations(client), repository,
			new EventsRebuildProperties(true, Duration.ofSeconds(1), Duration.ofMillis(200), Duration.ofDays(1),
				Duration.ofMinutes(1), 2, 2_000_000_000L, 300, Duration.ofMinutes(5)), Clock.systemUTC());
	}

	@AfterEach
	void restoreFinishedState() {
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
				expected = snapshot();
			}
			pausedWhileSwitching |= phase == EventsRebuildPhase.SWITCHING && repository.isIngestPaused();
		}

		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(pausedWhileSwitching).isTrue();
		assertThat(repository.isIngestPaused()).isFalse();
		assertThat(EventsTableSwitch.hasTargetShape(client, "events")).isTrue();
		assertThat(EventsTableSwitch.tableExists(client, "events_old")).isFalse();
		assertThat(EventsTableSwitch.tableExists(client, "events_v2")).isFalse();
		assertThat(snapshot()).isEqualTo(expected);

		long hourlyBefore = count("SELECT sum(event_count) AS total FROM events_hourly");
		long actorDaysBefore = count("SELECT count() AS total FROM actor_day");
		insertNewEvent();
		assertThat(count("SELECT sum(event_count) AS total FROM events_hourly")).isEqualTo(hourlyBefore + 1);
		assertThat(count("SELECT count() AS total FROM actor_day")).isEqualTo(actorDaysBefore + 1);
	}

	@Test
	void regressionCutShortSliceIsDiscardedInsteadOfCopiedTwice() {
		while (repository.phase() == EventsRebuildPhase.PENDING) {
			service.runNextUnit();
		}
		client.execute("INSERT INTO events_v2 (" + COLUMNS + ") SELECT " + COLUMNS + " FROM events LIMIT 50").join();
		repository.openSlice();
		Map<String, String> expected = snapshot();

		runToCompletion();

		assertThat(repository.phase()).isEqualTo(EventsRebuildPhase.DONE);
		assertThat(snapshot()).isEqualTo(expected);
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

	private void runToCompletion() {
		boolean moreWork = true;
		while (moreWork) {
			moreWork = service.runNextUnit();
		}
	}

	private void insertHistory() {
		client.execute("INSERT INTO actor_activity_names (project_id, actor_kind, event_name, revision, active) VALUES ('"
			+ projectId + "', 'generic', '', 1, 1)").join();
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
		client.execute("INSERT INTO events (" + COLUMNS + ") VALUES ('" + projectId + "', 'after', now64(3), now64(3), "
			+ "1, 'late', 'generic', 90, '{}')").join();
	}

	private Map<String, String> snapshot() {
		var row = client.queryAll(ALL_ROWS).getFirst();
		return Map.of("total", row.getString("total"), "hash", row.getString("hash"));
	}

	private long count(String sql) {
		return client.queryAll(sql).getFirst().getLong("total");
	}
}
