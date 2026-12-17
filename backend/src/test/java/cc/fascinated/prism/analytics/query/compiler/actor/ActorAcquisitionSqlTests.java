package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

class ActorAcquisitionSqlTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final String KIND = "player";
	private static final String DIMENSION = "utm_source";
	/** The partition property of the kind whose visits the partition tests select. */
	private static final String PARTITION_KEY = "world";
	private static final int RETENTION_DAYS = 1825;
	private static final Duration LATENESS = Duration.ofDays(7);
	private static final LocalDate HISTORY_FROM = LocalDate.parse("2026-05-01");
	private static final LocalDate DAY_ONE = LocalDate.parse("2026-06-01");
	/** Midnight of {@link #DAY_ONE} in epoch milliseconds. */
	private static final long DAY = 1_780_272_000_000L;
	private static final long HOUR = 3_600_000L;
	private static final Instant WATERMARK = Instant.parse("2026-06-10T00:00:00Z");

	private static Client client;
	private final UUID alpha = ActorVectors.project("alpha");
	private final UUID beta = ActorVectors.project("beta");

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@BeforeEach
	void migrateFreshSchema() {
		for (GenericRecord table : client.queryAll("SELECT name FROM system.tables WHERE database = currentDatabase()")) {
			client.execute("DROP TABLE IF EXISTS " + table.getString(1)).join();
		}
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
		new ActorActivityNames(client).publish(alpha, KIND, 1, rules());
	}

	@Test
	void undeclaredDimensionIsRejected() {
		ActorRequest request = cohortRequest("plan");

		assertThatThrownBy(() -> ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties()))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void dimensionOnANonCohortMetricIsRejected() {
		ActorRequest request = new ActorRequest(List.of(ActorMetric.SESSIONS), null, null,
			new ActorWindow(DAY_ONE, DAY_ONE), List.of(), DIMENSION, null);

		assertThatThrownBy(() -> ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties()))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void relationReadsFirstTouchStateAndNeverRawEvents() {
		String relation = ActorAcquisitionSql.relation(plan(), scan(DAY_ONE));

		assertThat(relation).contains("FROM actor_first_touch");
		assertThat(relation).doesNotContain("FROM events");
	}

	@Test
	void earliestTouchWinsEvenWhenInsertedLast() {
		seed(alpha, "a", true, "google", DAY + 2 * HOUR);
		seed(alpha, "a", true, "bing", DAY + HOUR);

		List<GenericRecord> rows = relation(alpha, scan(DAY_ONE));

		assertThat(rows).hasSize(1);
		assertThat(rows.getFirst().getString("value")).isEqualTo("bing");
	}

	@Test
	void unknownFirstTouchIsMeasuredNotInvented() {
		seed(alpha, "b", false, "", DAY + HOUR);

		List<GenericRecord> rows = relation(alpha, scan(DAY_ONE));

		assertThat(rows.getFirst().getString("actor_id")).isEqualTo("b");
		assertThat(rows.getFirst().getLong("present")).isZero();
	}

	@Test
	void otherProjectsWithTheSameActorIdAreNotMixedIn() {
		seed(alpha, "a", true, "bing", DAY + HOUR);
		seed(beta, "a", true, "reddit", DAY + 30 * 60_000L);

		List<GenericRecord> rows = relation(alpha, scan(DAY_ONE));

		assertThat(rows).hasSize(1);
		assertThat(rows.getFirst().getString("value")).isEqualTo("bing");
	}

	@Test
	void touchBeforeTheScanWindowIsExcluded() {
		seed(alpha, "a", true, "bing", DAY + HOUR);

		List<GenericRecord> rows = relation(alpha, scan(DAY_ONE.plusDays(1)));

		assertThat(rows).isEmpty();
	}

	@Test
	void valueGroupsAreCappedInTheCohortStatement() {
		ActorPlan plan = plan();
		ActorCoverage coverage = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, 1L);

		String sql = ActorQueryCompiler.compile(plan, coverage, properties()).statements().getFirst().sql();

		assertThat(sql).contains("LIMIT " + ActorAcquisitionSql.MAX_VALUE_GROUPS);
		assertThat(sql).contains("FROM actor_first_touch");
	}

	@Test
	void winnerReceivedAfterTheWatermarkIsNotReported() {
		seed(alpha, "late", true, "google", WATERMARK.toEpochMilli() + HOUR);

		assertThat(relation(alpha, scan(DAY_ONE))).isEmpty();
	}

	@Test
	void partitionFilterNarrowsEntrantsButNeverChangesTheirValue() {
		seed(alpha, "a", true, "bing", DAY + HOUR);
		seed(alpha, "b", true, "reddit", DAY + HOUR);
		insertJoin("a", DAY + 2 * HOUR, "{\"world\":\"lobby\"}");
		insertJoin("b", DAY + 2 * HOUR, "{\"world\":\"survival\"}");

		assertThat(entrantsByValue(null)).isEqualTo(Map.of("bing", 1L, "reddit", 1L));
		assertThat(entrantsByValue("lobby")).as("only the lobby visitor is an entrant, under its actor-wide value")
			.isEqualTo(Map.of("bing", 1L));
	}

	@Test
	void valueGroupsBeyondTheCapFoldIntoOtherWhileMissingGroupsStayVisible() {
		for (int index = 0; index <= ActorAcquisitionSql.MAX_VALUE_GROUPS; index++) {
			String actorId = String.format("v%02d", index);
			seed(alpha, actorId, true, String.format("source-%02d", index), DAY + HOUR);
			insertJoin(actorId, DAY + 2 * HOUR, "{}");
		}
		seed(alpha, "unknown", false, "", DAY + HOUR);
		insertJoin("unknown", DAY + 2 * HOUR, "{}");
		ActorPlan plan = plan(alpha, null);

		List<GenericRecord> rows = cohortRows(plan);

		assertThat(rows.stream().filter((row) -> row.getString("group_state").equals("value")).count())
			.isEqualTo(ActorAcquisitionSql.MAX_VALUE_GROUPS);
		assertThat(groupRow(rows, "other", "").getLong("entrants")).as("the 51st value folds into other").isEqualTo(1);
		assertThat(groupRow(rows, "unknown", "").getLong("entrants")).as("a measured absence is never folded")
			.isEqualTo(1);
		assertThat(groupRow(rows, "all", "").getLong("entrants")).isEqualTo(ActorAcquisitionSql.MAX_VALUE_GROUPS + 2L);
	}

	@Test
	void mostFrequentValuesTakeTheCapAndTiesFollowTheValueOrder() {
		for (int index = 0; index <= ActorAcquisitionSql.MAX_VALUE_GROUPS; index++) {
			String actorId = String.format("v%02d", index);
			seed(alpha, actorId, true, String.format("source-%02d", index), DAY + HOUR);
			insertJoin(actorId, DAY + 2 * HOUR, "{}");
		}
		for (String actorId : List.of("p1", "p2")) {
			seed(alpha, actorId, true, "zz-popular", DAY + HOUR);
			insertJoin(actorId, DAY + 2 * HOUR, "{}");
		}

		List<GenericRecord> rows = cohortRows(plan(alpha, null));

		assertThat(rows.stream().filter((row) -> row.getString("group_state").equals("value")).count())
			.isEqualTo(ActorAcquisitionSql.MAX_VALUE_GROUPS);
		assertThat(groupRow(rows, "value", "zz-popular").getLong("entrants"))
			.as("the most frequent value keeps its slot however late it sorts").isEqualTo(2);
		assertThat(groupRow(rows, "other", "").getLong("entrants"))
			.as("ties at the cap keep the first values in order and fold the rest").isEqualTo(2);
		assertThat(groupRow(rows, "value", "source-48").getLong("entrants")).isEqualTo(1);
	}

	@Test
	void serverFilterWithoutVisitsHasNoEntrants() {
		seed(alpha, "a", true, "bing", DAY + HOUR);
		insertJoin("a", DAY + 2 * HOUR, "{\"world\":\"lobby\"}");

		assertThat(entrantsByValue("creative")).isEmpty();
	}

	@Test
	void entrantWithoutAFirstTouchIsCountedOutsideEveryValue() {
		seed(alpha, "a", true, "bing", DAY + HOUR);
		insertJoin("a", DAY + 2 * HOUR, "{}");
		insertJoin("c", DAY + 2 * HOUR, "{}");

		assertThat(entrantsByValue(null)).isEqualTo(Map.of("bing", 1L));
		long unmeasured = cohortRows(plan(alpha, null)).stream()
			.filter((row) -> !List.of("all", "value").contains(row.getString("group_state")))
			.mapToLong((row) -> row.getLong("entrants"))
			.sum();
		assertThat(unmeasured).as("the actor with no first touch is a group of its own, never a value").isEqualTo(1);
	}

	/**
	 * Runs the grouped cohort statement for 2026-06-01 at D7 and returns the entrants of each value group, with the
	 * partition the request selects.
	 *
	 * @param partitionValue the partition to select, or {@code null} for every partition
	 * @return the entrant count of each value group that has entrants
	 */
	private Map<String, Long> entrantsByValue(String partitionValue) {
		Map<String, Long> entrants = new HashMap<>();
		for (GenericRecord row : cohortRows(plan(alpha, partitionValue))) {
			if (row.getString("group_state").equals("value") && row.getLong("entrants") > 0) {
				entrants.put(row.getString("group_value"), row.getLong("entrants"));
			}
		}
		return entrants;
	}

	/**
	 * Builds the plan of the D7 cohort request on {@link #DAY_ONE}, grouped by {@link #DIMENSION}.
	 *
	 * @param projectId      the project
	 * @param partitionValue the partition to select, or {@code null} for every partition
	 * @return the plan, over a kind whose partition is {@link #PARTITION_KEY}
	 */
	private ActorPlan plan(UUID projectId, String partitionValue) {
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE), null, partitionValue,
			new ActorWindow(DAY_ONE, DAY_ONE.plusDays(6)), List.of(7), DIMENSION, null);
		return ActorQueryCompiler.plan(projectId, pack(), rules(PARTITION_KEY), request, RETENTION_DAYS, properties());
	}

	/**
	 * Runs the compiled cohort statement and keeps the rows of the cohort day {@link #DAY_ONE} at D7.
	 *
	 * @param plan the cohort plan
	 * @return the rows of every group of that cohort
	 */
	private List<GenericRecord> cohortRows(ActorPlan plan) {
		ActorCoverage coverage = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, 1L);
		ActorStatement statement = ActorQueryCompiler.compile(plan, coverage, properties()).statements().getFirst();
		List<GenericRecord> rows = new ArrayList<>();
		for (GenericRecord row : client.queryAll(statement.sql(), statement.parameters())) {
			if (row.getString("cohort_day").equals(DAY_ONE.toString()) && row.getLong("horizon") == 7) {
				rows.add(row);
			}
		}
		return rows;
	}

	private static GenericRecord groupRow(List<GenericRecord> rows, String groupState, String groupValue) {
		for (GenericRecord row : rows) {
			if (row.getString("group_state").equals(groupState) && row.getString("group_value").equals(groupValue)) {
				return row;
			}
		}
		throw new AssertionError("no " + groupState + " group " + groupValue);
	}

	private void insertJoin(String actorId, long atMs, String propertiesJson) {
		ActorFixtures.insertEvent(client, alpha, KIND, "player.join", actorId, atMs, atMs + 1000, propertiesJson);
	}

	private void seed(UUID projectId, String actorId, boolean present, String value, long atMs) {
		ActorFixtures.seedFirstTouch(client, projectId, KIND, DIMENSION, actorId, present, value, atMs);
	}

	private List<GenericRecord> relation(UUID projectId, ActorScan scan) {
		ActorPlan plan = plan(projectId);
		String sql = "SELECT actor_id, present, value FROM (" + ActorAcquisitionSql.relation(plan, scan)
			+ ") ORDER BY actor_id";
		return client.queryAll(sql, ActorSql.parameters(plan, scan));
	}

	private ActorPlan plan() {
		return plan(alpha);
	}

	private ActorPlan plan(UUID projectId) {
		return ActorQueryCompiler.plan(projectId, pack(), rules(), cohortRequest(DIMENSION), RETENTION_DAYS,
			properties());
	}

	private static ActorScan scan(LocalDate scanFrom) {
		return new ActorScan(scanFrom, LocalDate.parse("2026-06-10"), LocalDate.parse("2026-06-10"), DAY_ONE,
			DAY_ONE.plusDays(6), WATERMARK, 1L);
	}

	private static ActorRequest cohortRequest(String dimension) {
		return new ActorRequest(List.of(ActorMetric.COHORT_SIZE), null, null,
			new ActorWindow(DAY_ONE, DAY_ONE.plusDays(6)), List.of(7), dimension, null);
	}

	private static ActorRules rules() {
		return rules(null);
	}

	private static ActorRules rules(String partition) {
		ActorRules.Stream backend = new ActorRules.Stream("backend", false, List.of("paper"), "player.join",
			"player.heartbeat", "player.quit", null, 60, null);
		return new ActorRules(1, KIND, "Player", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), partition, ActorRules.Mode.NONE,
			List.of(backend), null, List.of(),
			List.of(new ActorRules.Acquisition(DIMENSION, ValueFormat.TEXT, 64, null)));
	}

	private static ProjectPack pack() {
		return new ProjectPack("test", "Test", List.of(), List.of(), Map.of(), Map.of(), List.of(), List.of(),
			Map.of(), null, List.of());
	}

	private static QueryProperties properties() {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700);
	}
}
