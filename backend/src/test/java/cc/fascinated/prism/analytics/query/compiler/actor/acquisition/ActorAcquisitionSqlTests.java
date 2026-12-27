package cc.fascinated.prism.analytics.query.compiler.actor.acquisition;

import static cc.fascinated.prism.support.ActorFixtures.groupRow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.TestProperties;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ActorAcquisitionSqlTests {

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

	private static ClickHouseTestDatabase database;

	private static Client client;
	private final UUID alpha = ActorVectors.project("alpha");
	private final UUID beta = ActorVectors.project("beta");

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@BeforeEach
	void migrateFreshSchema() {
		database.clear();
		new ActorActivityNames(client).publish(alpha, KIND, 1, rules());
	}

	@ParameterizedTest
	@MethodSource("invalidDimensionRequests")
	void rejectsBadDimensionRequests(ActorRequest request, String messagePart) {
		assertThatThrownBy(() -> ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, TestProperties.query()))
			.isInstanceOfSatisfying(ApiException.class, (exception) -> {
				assertThat(exception.getCode()).isEqualTo("invalid_query");
				assertThat(exception.getMessage()).contains(messagePart);
			});
	}

	/**
	 * Requests that the compiler must refuse, each with the message part that names its rule: an undeclared dimension,
	 * and a dimension on a metric that is not a cohort.
	 *
	 * @return the invalid requests and their expected message parts
	 */
	static Stream<Arguments> invalidDimensionRequests() {
		return Stream.of(
			Arguments.of(cohortRequest("plan"), "must name a declared acquisition dimension"),
			Arguments.of(new ActorRequest(List.of(ActorMetric.SESSIONS), null, null,
				new ActorWindow(DAY_ONE, DAY_ONE), List.of(), DIMENSION, null), "applies to cohort metrics only"));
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
		ActorPartition partition = partitionValue == null ? null : new ActorPartition(partitionValue, List.of());
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE), null, partition,
			new ActorWindow(DAY_ONE, DAY_ONE.plusDays(6)), List.of(7), DIMENSION, null);
		return ActorQueryCompiler.plan(projectId, pack(), rules(PARTITION_KEY), request, RETENTION_DAYS, TestProperties.query());
	}

	/**
	 * Runs the compiled cohort statement and keeps the rows of the cohort day {@link #DAY_ONE} at D7.
	 *
	 * @param plan the cohort plan
	 * @return the rows of every group of that cohort
	 */
	private List<GenericRecord> cohortRows(ActorPlan plan) {
		ActorCoverage coverage = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, 1L, 1L);
		ActorStatement statement = ActorQueryCompiler.compile(plan, coverage, TestProperties.query()).statements().getFirst();
		List<GenericRecord> rows = new ArrayList<>();
		for (GenericRecord row : client.queryAll(statement.sql(), statement.parameters())) {
			if (row.getString("cohort_day").equals(DAY_ONE.toString()) && row.getLong("horizon") == 7) {
				rows.add(row);
			}
		}
		return rows;
	}

	private void insertJoin(String actorId, long atMs, String propertiesJson) {
		ActorFixtures.insertEvent(client, alpha, KIND, "player.join", actorId, atMs, atMs + 1000, propertiesJson);
	}

	private void seed(UUID projectId, String actorId, boolean present, String value, long atMs) {
		ActorFixtures.seedFirstTouch(client, projectId, KIND, DIMENSION, actorId, present, value, atMs);
	}

	private List<GenericRecord> relation(UUID projectId, ActorScan scan) {
		ActorPlan plan = plan(projectId);
		String sql = "SELECT actor_id, present, value FROM (" + ActorAcquisitionSql.relation(plan.acquisitionDimension())
			+ ") ORDER BY actor_id";
		return client.queryAll(sql, ActorSql.parameters(plan, scan));
	}

	private ActorPlan plan(UUID projectId) {
		return ActorQueryCompiler.plan(projectId, pack(), rules(), cohortRequest(DIMENSION), RETENTION_DAYS,
			TestProperties.query());
	}

	private static ActorScan scan(LocalDate scanFrom) {
		return new ActorScan(scanFrom, LocalDate.parse("2026-06-10"), LocalDate.parse("2026-06-10"), DAY_ONE,
			DAY_ONE.plusDays(6), WATERMARK, 1L, 1L);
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
			List.of(new ActorRules.Acquisition(DIMENSION, ValueFormat.TEXT, 64, null, null)), null);
	}

	private static ProjectPack pack() {
		return new ProjectPack("test", "Test", List.of(), List.of(), Map.of(), Map.of(), List.of(), List.of(),
			Map.of(), null, List.of(), List.of());
	}

}
