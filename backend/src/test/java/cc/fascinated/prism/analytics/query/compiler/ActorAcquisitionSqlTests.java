package cc.fascinated.prism.analytics.query.compiler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMigrator;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
			new ActorWindow(DAY_ONE, DAY_ONE), List.of(), DIMENSION);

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

	private void seed(UUID projectId, String actorId, boolean present, String value, long atMs) {
		String digest = "'digest-" + actorId + "-" + atMs + "'";
		client.execute("INSERT INTO actor_first_touch (project_id, actor_kind, actor_id, dimension, revision, "
			+ "first_state, first_at, retention_days) SELECT toUUID('" + projectId + "'), '" + KIND + "', '" + actorId
			+ "', '" + DIMENSION + "', 1, argMinState(tuple(toUInt8(" + (present ? 1 : 0) + "), '" + value
			+ "'), tuple(fromUnixTimestamp64Milli(" + atMs + "), fromUnixTimestamp64Milli(" + atMs + "), " + digest
			+ ")), fromUnixTimestamp64Milli(" + atMs + "), " + RETENTION_DAYS).join();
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
			new ActorWindow(DAY_ONE, DAY_ONE.plusDays(6)), List.of(7), dimension);
	}

	private static ActorRules rules() {
		ActorRules.Stream backend = new ActorRules.Stream("backend", false, List.of("paper"), "player.join",
			"player.heartbeat", "player.quit", null, 60, null);
		return new ActorRules(1, KIND, "Player", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), null, ActorRules.Mode.NONE,
			List.of(backend), null, List.of(),
			List.of(new ActorRules.Acquisition(DIMENSION, ValueFormat.TEXT, 64, null)));
	}

	private static ProjectPack pack() {
		return new ProjectPack("test", "Test", List.of(), List.of(), Map.of(), Map.of(), List.of(), List.of(),
			Map.of(), null);
	}

	private static QueryProperties properties() {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700);
	}
}
