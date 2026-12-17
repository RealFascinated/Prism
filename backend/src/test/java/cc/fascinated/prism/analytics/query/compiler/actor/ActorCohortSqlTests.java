package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;
import tools.jackson.databind.JsonNode;

class ActorCohortSqlTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final String KIND = "web";
	private static final String EVENT = "page_view";
	/** The acquisition dimension the web entrants are grouped by. */
	private static final String UTM = "utm_source";
	private static final int RETENTION_DAYS = 1825;
	private static final Duration LATENESS = Duration.ofDays(7);
	private static final LocalDate HISTORY_FROM = LocalDate.parse("2025-12-01");
	private static final int HORIZON = 7;

	private static Client client;
	private final UUID alpha = ActorVectors.project("alpha");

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
		new ActorActivityNames(client).publish(ActorVectors.project("beta"), KIND, 1, rules());
	}

	@Test
	void d7TwoStartersOneReturnMatchesVectorOnlyOnceSettled() {
		JsonNode caseNode = ActorVectors.caseNamed("cohorts", "d7-two-starters-one-return");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);

		for (JsonNode expected : caseNode.get("expected")) {
			Instant watermark = Instant.ofEpochMilli(expected.get("watermark").asLong());
			GenericRecord row = cohortRow(watermark, "2026-01-01");

			assertThat(row.getLong("entrants")).isEqualTo(expected.get("entrants").asLong());
			assertThat(row.getLong("returned_actors")).isEqualTo(expected.get("returned").asLong());
			assertThat(settled(watermark)).isEqualTo(expected.get("settled").asBoolean());
			if (expected.get("settled").asBoolean()) {
				assertThat((double) row.getLong("returned_actors") / row.getLong("entrants"))
					.isEqualTo(expected.get("retention").asDouble());
			}
		}
	}

	@Test
	void returnOnD6AndD8GivesNoD7CreditAndD6ReturnPreventsChurn() {
		JsonNode caseNode = ActorVectors.caseNamed("cohorts", "d6-and-d8-give-no-credit");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);
		Instant settledWatermark = Instant.ofEpochMilli(caseNode.get("expected").get(0).get("watermark").asLong());

		GenericRecord row = cohortRow(settledWatermark, "2026-01-01");

		assertThat(row.getLong("entrants")).isEqualTo(1);
		assertThat(row.getLong("returned_actors")).isZero();
		assertThat(row.getLong("baseline")).isEqualTo(1);
		assertThat(row.getLong("churned")).as("a return on D6 keeps the seven-day churn at zero").isZero();
	}

	@Test
	void churnCountsOnlyActivesAbsentForTheWholeHorizon() {
		JsonNode caseNode = ActorVectors.caseNamed("cohorts", "d7-two-starters-one-return");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);
		Instant settledWatermark = Instant.ofEpochMilli(caseNode.get("expected").get(1).get("watermark").asLong());

		GenericRecord row = cohortRow(settledWatermark, "2026-01-01");

		assertThat(row.getLong("baseline")).as("distinct actives on the day").isEqualTo(2);
		assertThat(row.getLong("churned")).as("a2 never returns; a1 returns on D7").isEqualTo(1);
	}

	@Test
	void settledThroughFollowsTheLatenessAllowance() {
		Instant settledWatermark = Instant.parse("2026-01-16T00:00:00Z");
		ActorCoverage settled = new ActorCoverage(settledWatermark, HISTORY_FROM, true, LATENESS, 1L);
		ActorCoverage justBefore = new ActorCoverage(settledWatermark.minusMillis(1), HISTORY_FROM, true, LATENESS, 1L);

		assertThat(settled.settledThrough()).isEqualTo(LocalDate.parse("2026-01-08"));
		assertThat(justBefore.settledThrough()).isEqualTo(LocalDate.parse("2026-01-07"));
	}

	@Test
	void scopedEntrantsNarrowCohortsReturnsAndChurnTogether() {
		JsonNode caseNode = ActorVectors.caseNamed("cohorts", "d7-two-starters-one-return");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);
		Instant watermark = Instant.ofEpochMilli(caseNode.get("expected").get(1).get("watermark").asLong());
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE, ActorMetric.CHURN), null, null,
			new ActorWindow(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01")), List.of(HORIZON), null, null);
		ActorPlan plan = ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties());
		LocalDate receiptDay = LocalDate.parse("2026-01-16");
		ActorScan scan = new ActorScan(HISTORY_FROM, receiptDay.plusDays(1), receiptDay,
			LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01"), watermark, 1L);
		ActorStatement statement = ActorCohortSql.statement(plan, scan, "SELECT 'a2'", null);

		GenericRecord row = null;
		for (GenericRecord record : client.queryAll(statement.sql(), statement.parameters())) {
			if (record.getString("cohort_day").equals("2026-01-01")) {
				row = record;
			}
		}

		assertThat(row).isNotNull();
		assertThat(row.getLong("entrants")).as("only the scoped actor is an entrant").isEqualTo(1);
		assertThat(row.getLong("returned_actors")).isZero();
		assertThat(row.getLong("baseline")).as("the baseline is scoped too").isEqualTo(1);
		assertThat(row.getLong("churned")).isEqualTo(1);
	}

	@Test
	void d7WholeRangeOfOneCohortMatchesTheVector() {
		JsonNode caseNode = ActorVectors.caseNamed("cohorts", "d7-two-starters-one-return");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);
		Instant settledWatermark = Instant.ofEpochMilli(caseNode.get("expected").get(1).get("watermark").asLong());

		ActorWholeRangeRetention whole = wholeRange("2026-01-01", "2026-01-01", settledWatermark);

		assertThat(whole.cohortSize()).isEqualTo(2);
		assertThat(whole.retainedActors()).isEqualTo(1);
		assertThat(whole.retention()).isEqualTo(0.5);
	}

	@Test
	void wholeRangeWeighsCohortsByEntrantsAndLeavesUnsettledOnesOut() {
		Instant watermark = Instant.parse("2026-01-24T00:00:00Z");
		insertPageView("a1", "2026-01-01T09:00:00Z", "{}");
		insertPageView("a2", "2026-01-01T10:00:00Z", "{}");
		insertPageView("a1", "2026-01-08T09:00:00Z", "{}");
		insertPageView("b1", "2026-01-03T09:00:00Z", "{}");
		insertPageView("b2", "2026-01-03T10:00:00Z", "{}");
		insertPageView("b3", "2026-01-03T11:00:00Z", "{}");
		insertPageView("c1", "2026-01-12T09:00:00Z", "{}");
		insertPageView("c1", "2026-01-15T09:00:00Z", "{}");

		ActorWholeRangeRetention whole = wholeRange("2026-01-01", "2026-01-12", watermark);

		assertThat(whole.cohortSize()).as("2 entrants of 01-01 and 3 of 01-03; the 01-12 cohort is unsettled").isEqualTo(5);
		assertThat(whole.retainedActors()).as("only a1 returns on D7 of a settled cohort").isEqualTo(1);
		assertThat(whole.retention()).as("1 of 5, not the mean of the daily ratios 0.5 and 0").isEqualTo(0.2);
		assertThat(whole.immatureCohorts()).as("cohort days 01-10 to 01-12 have not settled").isEqualTo(3);
	}

	@Test
	void wholeRangeOfOnlyUnsettledCohortsHasNoRetention() {
		insertPageView("c1", "2026-01-12T09:00:00Z", "{}");
		insertPageView("c1", "2026-01-15T09:00:00Z", "{}");

		ActorWholeRangeRetention whole = wholeRange("2026-01-12", "2026-01-12", Instant.parse("2026-01-24T00:00:00Z"));

		assertThat(whole.cohortSize()).isNull();
		assertThat(whole.retention()).isNull();
		assertThat(whole.immatureCohorts()).isEqualTo(1);
	}

	@Test
	void webReturnIsCreditedToTheEntrantsFirstTouchValue() {
		seedWebEntrants();
		insertPageView("a1", "2026-01-08T09:00:00Z", "{\"utm_source\":\"bing\"}");

		List<GenericRecord> rows = acquisitionRows(Instant.parse("2026-01-24T00:00:00Z"));

		assertThat(valueRow(rows, "google").getLong("returned_actors")).as("a1 came from google and returned via bing")
			.isEqualTo(1);
		assertThat(valueRow(rows, "bing").getLong("returned_actors")).isZero();
	}

	@Test
	void webEntrantWithoutAFirstTouchIsIncompleteAndLeftOutOfAll() {
		seedWebEntrants();

		List<GenericRecord> rows = acquisitionRows(Instant.parse("2026-01-24T00:00:00Z"));

		assertThat(groupRow(rows, "incomplete", "").getLong("entrants"))
			.as("a3 has a first page view but no first touch yet").isEqualTo(1);
		assertThat(groupRow(rows, "all", "").getLong("entrants")).as("the incomplete entrant is not counted in all")
			.isEqualTo(2);
	}

	@Test
	@Disabled("bug: D06")
	void regressionFutureCohortDaysStayOutsideTheGridAndImmatureCount() {
		LocalDate watermarkDay = LocalDate.parse("2026-01-03");
		Instant watermark = Instant.parse("2026-01-03T12:00:00Z");
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE), null, null,
			new ActorWindow(watermarkDay, watermarkDay.plusDays(2)), List.of(HORIZON), null, null);
		ActorPlan plan = ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties());
		ActorCoverage coverage = new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1);
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage, properties());
		ActorStatement statement = compiled.statements().getFirst();
		List<ActorCohortCount> cells = client.queryAll(statement.sql(), statement.parameters()).stream()
			.map((row) -> new ActorCohortCount(LocalDate.parse(row.getString("cohort_day")), HORIZON,
				"all", "", row.getLong("entrants"), row.getLong("returned_actors"), row.getLong("baseline"),
				row.getLong("churned")))
			.toList();
		ActorWholeRangeRetention whole = ActorResults.wholeRange(compiled.scan(), coverage, cells, HORIZON);

		assertThat(compiled.scan().lastDay()).isEqualTo(watermarkDay);
		assertSoftly((assertions) -> {
			assertions.assertThat(cells).extracting(ActorCohortCount::day).containsExactly(watermarkDay);
			assertions.assertThat(whole.immatureCohorts()).isEqualTo(1);
		});
	}

	/**
	 * Seeds two web entrants with first touches (google and bing) and one whose first page view has no first touch yet,
	 * all on 2026-01-01.
	 */
	private void seedWebEntrants() {
		ActorFixtures.seedFirstTouch(client, alpha, KIND, UTM, "a1", true, "google", at("2026-01-01T09:00:00Z"));
		ActorFixtures.seedFirstTouch(client, alpha, KIND, UTM, "a2", true, "bing", at("2026-01-01T10:00:00Z"));
		insertPageView("a1", "2026-01-01T09:00:00Z", "{}");
		insertPageView("a2", "2026-01-01T10:00:00Z", "{}");
		insertPageView("a3", "2026-01-01T11:00:00Z", "{}");
	}

	/**
	 * Runs the grouped cohort statement for 2026-01-01 at D7 and returns its rows.
	 *
	 * @param watermark the receipt watermark the statement reads up to
	 * @return the rows for every group of the cohort
	 */
	private List<GenericRecord> acquisitionRows(Instant watermark) {
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE, ActorMetric.RETAINED_ACTORS), null,
			null, new ActorWindow(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01")), List.of(HORIZON), UTM, null);
		List<GenericRecord> rows = new ArrayList<>();
		for (GenericRecord row : cohortRows(request, watermark)) {
			if (row.getString("cohort_day").equals("2026-01-01") && row.getLong("horizon") == HORIZON) {
				rows.add(row);
			}
		}
		return rows;
	}

	private static GenericRecord valueRow(List<GenericRecord> rows, String value) {
		return groupRow(rows, "value", value);
	}

	private static GenericRecord groupRow(List<GenericRecord> rows, String groupState, String groupValue) {
		for (GenericRecord row : rows) {
			if (row.getString("group_state").equals(groupState) && row.getString("group_value").equals(groupValue)) {
				return row;
			}
		}
		throw new AssertionError("no " + groupState + " group " + groupValue);
	}

	private void insertPageView(String actorId, String timestamp, String propertiesJson) {
		long atMs = at(timestamp);
		ActorFixtures.insertEvent(client, alpha, KIND, EVENT, actorId, atMs, atMs + 1000, propertiesJson);
	}

	private static long at(String instant) {
		return Instant.parse(instant).toEpochMilli();
	}

	/**
	 * Sums the whole-range D7 retention of one cohort window from the statement's rows, as the response would.
	 *
	 * @param firstDay  the first cohort day, {@code yyyy-MM-dd}
	 * @param lastDay   the last cohort day, {@code yyyy-MM-dd}
	 * @param watermark the receipt watermark the statement reads up to
	 * @return the whole-range retention at D7
	 */
	private ActorWholeRangeRetention wholeRange(String firstDay, String lastDay, Instant watermark) {
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE, ActorMetric.RETAINED_ACTORS), null,
			null, new ActorWindow(LocalDate.parse(firstDay), LocalDate.parse(lastDay)), List.of(HORIZON), null, null);
		List<ActorCohortCount> cells = new ArrayList<>();
		for (GenericRecord row : cohortRows(request, watermark)) {
			if (row.getString("group_state").equals("all")) {
				cells.add(new ActorCohortCount(LocalDate.parse(row.getString("cohort_day")),
					(int) row.getLong("horizon"), "all", "", row.getLong("entrants"), row.getLong("returned_actors"),
					row.getLong("baseline"), row.getLong("churned")));
			}
		}
		ActorCoverage coverage = new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1L);
		return ActorResults.wholeRange(scanFor(request, watermark), coverage, cells, HORIZON);
	}

	/**
	 * Runs the cohort statement of a request, with the scope the compiler gives a non-partitioned read.
	 *
	 * @param request   the cohort request
	 * @param watermark the receipt watermark the statement reads up to
	 * @return every row of the statement
	 */
	private List<GenericRecord> cohortRows(ActorRequest request, Instant watermark) {
		ActorPlan plan = ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties());
		ActorStatement statement = ActorCohortSql.statement(plan, scanFor(request, watermark), null, null);
		return client.queryAll(statement.sql(), statement.parameters());
	}

	private static ActorScan scanFor(ActorRequest request, Instant watermark) {
		LocalDate receiptDay = LocalDate.ofInstant(watermark, ZoneOffset.UTC);
		return new ActorScan(HISTORY_FROM, receiptDay.plusDays(1), receiptDay, request.window().firstDay(),
			request.window().lastDay(), watermark, 1L);
	}

	private GenericRecord cohortRow(Instant watermark, String cohortDay) {
		ActorCoverage coverage = new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1L);
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE, ActorMetric.RETAINED_ACTORS,
			ActorMetric.RETENTION, ActorMetric.CHURN), null, null,
			new ActorWindow(LocalDate.parse(cohortDay), LocalDate.parse(cohortDay)), List.of(HORIZON), null, null);
		ActorPlan plan = ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, properties());
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage, properties());
		assertThat(compiled.statements()).hasSize(1);
		ActorStatement statement = compiled.statements().getFirst();
		for (GenericRecord record : client.queryAll(statement.sql(), statement.parameters())) {
			if (record.getString("cohort_day").equals(cohortDay)) {
				return record;
			}
		}
		throw new AssertionError("no cohort row for " + cohortDay);
	}

	private boolean settled(Instant watermark) {
		return new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1L).settled(LocalDate.parse("2026-01-08"));
	}

	private static ActorRules rules() {
		return new ActorRules(1, KIND, "Visitor", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), null, ActorRules.Mode.NONE, List.of(),
			null, List.of(EVENT), List.of(new ActorRules.Acquisition(UTM, ValueFormat.TEXT, 64, null)));
	}

	private static ProjectPack pack() {
		ProjectPack.EventDescriptor pageView = new ProjectPack.EventDescriptor(EVENT, "Page view", List.of("web"), true,
			List.of(), List.of(), List.of(), null);
		return new ProjectPack("web", "Web", List.of(), List.of(), Map.of(), Map.of(), List.of(pageView), List.of(),
			Map.of(), null, List.of());
	}

	private static QueryProperties properties() {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700);
	}
}
