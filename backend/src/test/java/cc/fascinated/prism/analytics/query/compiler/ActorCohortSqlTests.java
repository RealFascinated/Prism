package cc.fascinated.prism.analytics.query.compiler;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMigrator;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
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
import tools.jackson.databind.JsonNode;

class ActorCohortSqlTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final String KIND = "web";
	private static final String EVENT = "page_view";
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
			new ActorWindow(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01")), List.of(HORIZON), null);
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

	private GenericRecord cohortRow(Instant watermark, String cohortDay) {
		ActorCoverage coverage = new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1L);
		ActorRequest request = new ActorRequest(List.of(ActorMetric.COHORT_SIZE, ActorMetric.RETAINED_ACTORS,
			ActorMetric.RETENTION, ActorMetric.CHURN), null, null,
			new ActorWindow(LocalDate.parse(cohortDay), LocalDate.parse(cohortDay)), List.of(HORIZON), null);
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
			null, List.of(EVENT), List.of());
	}

	private static ProjectPack pack() {
		ProjectPack.EventDescriptor pageView = new ProjectPack.EventDescriptor(EVENT, "Page view", List.of("web"), true,
			List.of(), List.of(), null);
		return new ProjectPack("web", "Web", List.of(), List.of(), Map.of(), Map.of(), List.of(pageView), List.of(),
			Map.of(), null);
	}

	private static QueryProperties properties() {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700);
	}
}
