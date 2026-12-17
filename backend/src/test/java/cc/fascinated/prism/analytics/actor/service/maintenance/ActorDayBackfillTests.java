package cc.fascinated.prism.analytics.actor.service.maintenance;

import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static cc.fascinated.prism.support.SessionFixtures.quitSession;
import static cc.fascinated.prism.support.SessionFixtures.target;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import com.clickhouse.client.api.Client;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ActorDayBackfillTests {

	private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	private static final String ACTIVE_NAMES = "SELECT project_id, actor_kind, event_name FROM actor_activity_names "
		+ "GROUP BY project_id, actor_kind, event_name HAVING argMax(active, revision) = 1";
	private static final String ACTIVE_FILTER = "((project_id, actor_kind, event_name) IN (" + ACTIVE_NAMES + ") "
		+ "OR (project_id, actor_kind, '') IN (" + ACTIVE_NAMES + "))";
	private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
	private static final LocalDateTime NOW = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS);

	private static ClickHouseTestDatabase database;

	private static Client client;
	private static String actorDayViewDefinition;

	private final UUID projectA = UUID.randomUUID();
	private final UUID projectB = UUID.randomUUID();
	private ActorDayBackfillService backfill;

	@BeforeAll
	static void useSharedDatabase() {
		database = ClickHouseTestDatabase.shared();
		client = database.client();
		actorDayViewDefinition = client.queryAll("SHOW CREATE TABLE actor_day_mv").get(0).getString(1);
	}

	@BeforeEach
	void clearData() {
		database.clear();
		backfill = new ActorDayBackfillService(client);
	}

	/**
	 * Some tests drop the materialized view to backfill without it, so it is put back for the tests that follow.
	 */
	@AfterEach
	void restoreActorDayView() {
		client.execute("DROP VIEW IF EXISTS actor_day_mv").join();
		client.execute(actorDayViewDefinition).join();
	}

	@Test
	void backfilledHistoryMatchesRawKeysAndExtremaAfterRepeatedUnits() {
		client.execute("DROP VIEW actor_day_mv").join();
		publishActivity(projectA, "actor", "purchase");
		publishActivity(projectA, "generic");
		EventFixtures.insertStoredEvents(client,
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(2).plusMinutes(5), 60),
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(2).plusMinutes(50), 60),
			event(projectA, "actor", "purchase", "a2", NOW.minusDays(40), 60),
			event(projectA, "actor", "login", "a1", NOW.minusDays(2), 60),
			event(projectA, "actor", "purchase", "", NOW.minusDays(3), 60),
			event(projectA, "generic", "anything", "g1", NOW.minusDays(5), 60));

		backfillRetained(projectA, "actor", TODAY);
		backfillRetained(projectA, "generic", TODAY);
		optimizeActorDay();
		assertThat(expectedDays(TODAY)).isNotEmpty();
		assertThat(actualDays(TODAY)).isEqualTo(expectedDays(TODAY));
		assertThat(actualDays(TODAY)).noneMatch((row) -> row.startsWith("actor|") && row.contains("|login|"));

		backfillRetained(projectA, "actor", TODAY);
		backfillRetained(projectA, "generic", TODAY);
		optimizeActorDay();
		assertThat(actualDays(TODAY)).isEqualTo(expectedDays(TODAY));
	}

	@Test
	void currentInsertsAndReplayedBlocksMatchRawKeys() {
		publishActivity(projectA, "actor", "purchase");
		String purchase = event(projectA, "actor", "purchase", "a1", NOW.minusHours(4), 30);
		EventFixtures.insertStoredEvents(client, purchase,
			event(projectA, "actor", "purchase", "a1", NOW.minusHours(1), 30));
		EventFixtures.insertStoredEvents(client, purchase);

		backfillRetained(projectA, "actor", TODAY);
		optimizeActorDay();

		assertThat(expectedDays(TODAY)).isNotEmpty();
		assertThat(actualDays(TODAY)).isEqualTo(expectedDays(TODAY));
	}

	@Test
	void unitThatFailedHalfwayRetriesToTheSameResult() {
		client.execute("DROP VIEW actor_day_mv").join();
		publishActivity(projectA, "actor", "purchase");
		EventFixtures.insertStoredEvents(client,
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(1), 30),
			event(projectA, "actor", "purchase", "a2", NOW.minusDays(4), 30),
			event(projectA, "actor", "purchase", "a3", NOW.minusDays(6), 30));
		client.execute("INSERT INTO actor_day SELECT project_id, actor_kind, toDate(timestamp, 'UTC'), event_name, "
			+ "actor_id, min(timestamp), max(timestamp), max(retention_days) FROM events "
			+ "WHERE project_id = '" + projectA + "' AND toDate(timestamp, 'UTC') = toDate('" + TODAY.minusDays(1)
			+ "') GROUP BY project_id, actor_kind, toDate(timestamp, 'UTC'), event_name, actor_id").join();

		backfillRetained(projectA, "actor", TODAY);
		optimizeActorDay();

		assertThat(expectedDays(TODAY)).isNotEmpty();
		assertThat(actualDays(TODAY)).isEqualTo(expectedDays(TODAY));
	}

	@Test
	void expiredDaysAreNotBackfilled() {
		client.execute("DROP VIEW actor_day_mv").join();
		publishActivity(projectA, "actor", "purchase");
		LocalDate asOf = TODAY.plusDays(15);
		EventFixtures.insertStoredEvents(client,
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(20), 30),
			event(projectA, "actor", "purchase", "a2", NOW.minusDays(5), 30));

		backfillRetained(projectA, "actor", asOf);
		optimizeActorDay();

		assertThat(countActorDay(projectA, "day = toDate('" + TODAY.minusDays(20) + "')")).isZero();
		assertThat(expectedDays(asOf)).isNotEmpty();
		assertThat(actualDays(asOf)).isEqualTo(expectedDays(asOf));
	}

	@Test
	void lowerRetentionTouchesOnlyItsProject() {
		publishActivity(projectA, "actor", "purchase");
		publishActivity(projectB, "actor", "purchase");
		EventFixtures.insertStoredEvents(client,
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(2), 30),
			event(projectB, "actor", "purchase", "b1", NOW.minusDays(2), 30));
		backfillRetained(projectA, "actor", TODAY);
		backfillRetained(projectB, "actor", TODAY);

		new ProjectEventMaintenance(client, new ClickHouseMutations(client)).updateRetention(projectA, 5);

		assertThat(retentionsOf(projectA)).containsExactly(5);
		assertThat(retentionsOf(projectB)).containsExactly(30);
	}

	@Test
	void deletingAProjectRemovesOnlyItsHistory() {
		publishActivity(projectA, "actor", "purchase");
		publishActivity(projectB, "actor", "purchase");
		EventFixtures.insertStoredEvents(client,
			event(projectA, "actor", "purchase", "a1", NOW.minusDays(2), 30),
			event(projectB, "actor", "purchase", "b1", NOW.minusDays(2), 30));
		backfillRetained(projectA, "actor", TODAY);
		backfillRetained(projectB, "actor", TODAY);

		ProjectEventMaintenance maintenance = new ProjectEventMaintenance(client, new ClickHouseMutations(client));
		maintenance.deleteEvents(projectA);
		optimizeActorDay();

		assertThat(countActorDay(projectA, "1")).isZero();
		assertThat(countActorDay(projectB, "1")).isEqualTo(1);
		assertThat(maintenance.countEvents(projectA)).isZero();
	}

	@Test
	void deletingAProjectRemovesOnlyItsSessionRows() {
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target(projectA, "a1", 1),
			List.of(quitSession(0, 60_000)), List.of()));
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target(projectB, "b1", 1),
			List.of(quitSession(0, 60_000)), List.of()));
		SessionReader sessions = new SessionReader(client, new ObjectMapper());
		ProjectEventMaintenance maintenance = new ProjectEventMaintenance(client, new ClickHouseMutations(client));
		assertThat(maintenance.countEvents(projectA)).isEqualTo(1);

		maintenance.deleteEvents(projectA);

		assertThat(sessions.newestVersionsOfActor(projectA, KIND, "a1")).isEmpty();
		assertThat(sessions.newestVersionsOfActor(projectB, KIND, "b1")).hasSize(1);
		assertThat(maintenance.countEvents(projectA)).isZero();
	}

	@Test
	void kindIsBackfilledOnlyAfterEveryRetainedMonthCompletes() {
		publishActivity(projectA, "actor", "purchase");
		EventFixtures.insertStoredEvents(client, event(projectA, "actor", "purchase", "a1", NOW.minusDays(2), 30));
		List<ActorBackfillTarget> targets = List.of(new ActorBackfillTarget(projectA, "actor", 30));

		assertThat(backfill.isBackfilled(projectA, "actor", 30, TODAY)).isFalse();
		int unitsRun = 0;
		while (backfill.runNextUnit(targets, TODAY)) {
			unitsRun++;
		}

		assertThat(unitsRun).isEqualTo(ActorDayBackfillService.retainedMonths(30, TODAY).size());
		assertThat(backfill.isBackfilled(projectA, "actor", 30, TODAY)).isTrue();
		assertThat(backfill.runNextUnit(targets, TODAY)).isFalse();
	}

	private void publishActivity(UUID projectId, String kind, String... activity) {
		ActorRules rules = new ActorRules(1, kind, "Label", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.NONE, List.of(), null,
			List.of(activity), List.of());
		new ActorActivityNames(client).publish(projectId, kind, 1, rules);
	}

	private void backfillRetained(UUID projectId, String kind, LocalDate asOf) {
		for (YearMonth month = YearMonth.from(TODAY.minusDays(120)); !month.isAfter(YearMonth.from(TODAY.plusDays(60)));
			month = month.plusMonths(1)) {
			backfill.backfillUnit(projectId, kind, month, asOf);
		}
	}

	private void optimizeActorDay() {
		client.execute("OPTIMIZE TABLE actor_day FINAL").join();
	}

	private static String event(UUID projectId, String kind, String name, String actorId, LocalDateTime timestamp,
		int retentionDays) {
		return "('" + projectId + "', '" + kind + "', '" + name + "', '" + actorId + "', '"
			+ TIMESTAMP_FORMAT.format(timestamp) + "', " + retentionDays + ")";
	}

	private List<String> expectedDays(LocalDate asOf) {
		return keys("SELECT actor_kind, toString(day) AS day_text, event_name, actor_id, "
			+ "toString(min(first_at)) AS first_text, toString(max(last_at)) AS last_text, "
			+ "toString(max(retention_days)) AS retention_text FROM (SELECT actor_kind, toDate(timestamp, 'UTC') AS day, "
			+ "event_name, actor_id, timestamp AS first_at, timestamp AS last_at, retention_days FROM events "
			+ "WHERE project_id IN ('" + projectA + "', '" + projectB + "') AND actor_id != '' AND " + ACTIVE_FILTER
			+ " AND day + toIntervalDay(retention_days) > toDate('" + asOf + "')) "
			+ "GROUP BY actor_kind, day, event_name, actor_id ORDER BY actor_kind, day, event_name, actor_id");
	}

	private List<String> actualDays(LocalDate asOf) {
		return keys("SELECT actor_kind, toString(day) AS day_text, event_name, actor_id, "
			+ "toString(min(first_at)) AS first_text, toString(max(last_at)) AS last_text, "
			+ "toString(max(retention_days)) AS retention_text FROM actor_day "
			+ "WHERE project_id IN ('" + projectA + "', '" + projectB + "') "
			+ "AND day + toIntervalDay(retention_days) > toDate('" + asOf + "') "
			+ "GROUP BY actor_kind, day, event_name, actor_id ORDER BY actor_kind, day, event_name, actor_id");
	}

	private List<String> keys(String sql) {
		return client.queryAll(sql).stream()
			.map((record) -> String.join("|", record.getString("actor_kind"), record.getString("day_text"),
				record.getString("event_name"), record.getString("actor_id"), record.getString("first_text"),
				record.getString("last_text"), record.getString("retention_text")))
			.toList();
	}

	private long countActorDay(UUID projectId, String condition) {
		return client.queryAll("SELECT count() AS total FROM actor_day WHERE project_id = '" + projectId + "' AND "
			+ condition).get(0).getLong("total");
	}

	private List<Integer> retentionsOf(UUID projectId) {
		return client.queryAll("SELECT DISTINCT retention_days FROM actor_day WHERE project_id = '" + projectId + "'")
			.stream().map((record) -> record.getInteger("retention_days")).toList();
	}
}
