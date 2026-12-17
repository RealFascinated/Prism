package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.CohortMatrixCell;
import cc.fascinated.prism.analytics.query.dto.CohortMatrixRow;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.ReturnInterval;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

class RetentionMatrixTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final long DAY_MILLIS = 86_400_000L;
	private static final LocalDate COHORT_DAY = LocalDate.of(2026, 10, 5);
	private static final LocalDate OCTOBER = LocalDate.of(2026, 10, 1);
	private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);
	private static final String WINDOW_FROM = "2026-10-01T00:00:00Z";
	private static final String WINDOW_TO = "2026-10-12T00:00:00Z";

	@Autowired
	private ActorKindService actorKinds;

	@Autowired
	private ActorSnapshotService snapshots;

	@Autowired
	private ActorDayBackfillService backfill;

	@Autowired
	private ActorActivityNames activityNames;

	@Autowired
	private PackRegistry packs;

	@Autowired
	private QueryRunner runner;

	@Autowired
	private QueryProperties queryProperties;

	@Autowired
	private IngestProperties ingestProperties;

	@Autowired
	private ProjectRepository projects;

	@Autowired
	private ObjectMapper mapper;

	@Autowired
	private Client client;

	private ActorRetentionService retention;
	private UUID projectId;

	@BeforeEach
	void seedPublishedKind() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		retention = new ActorRetentionService(actorKinds, snapshots, backfill, packs, runner, queryProperties,
			ingestProperties, clock);
		projectId = ProjectFixtures.seedProject(jdbcTemplate, RETENTION_DAYS, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", projectId);
		ActorRules rules = packs.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("""
			INSERT INTO actor_kinds (project_id, kind, rules, published_revision, history_from, receipt_until, built_at)
			VALUES (?, ?, CAST(? AS jsonb), 1, ?, ?, ?)
			""", projectId, KIND, mapper.writeValueAsString(rules), Timestamp.from(HISTORY), Timestamp.from(WATERMARK),
			Timestamp.from(WATERMARK));
		activityNames.publish(projectId, KIND, 1, rules);
	}

	static Stream<Arguments> variantReturns() {
		return Stream.of(
			Arguments.of("exact", 2L, 1L),
			Arguments.of("rolling", 3L, 2L),
			Arguments.of("survival", 2L, 0L));
	}

	@ParameterizedTest
	@MethodSource("variantReturns")
	void returnedCountsFollowTheVariantRule(String variant, long returnedOnDayOne, long returnedOnDayTwo) {
		seedCohortWithReturns();

		CohortMatrixRow row = row(dayMatrix(variant, 7, 1), COHORT_DAY);

		assertThat(row.entrants()).isEqualTo(4L);
		assertThat(row.cells().get(1).returned()).isEqualTo(returnedOnDayOne);
		assertThat(row.cells().get(2).returned()).isEqualTo(returnedOnDayTwo);
		for (CohortMatrixCell cell : row.cells()) {
			assertThat(cell.returned() + cell.lost() + cell.pending()).isEqualTo(row.entrants());
		}
	}

	@Test
	void settledOutcomesLeaveNothingPendingAndKpisAreReported() {
		seedCohortWithReturns();

		CohortMatrix matrix = dayMatrix("exact", 7, 1);

		assertThat(row(matrix, COHORT_DAY).cells()).allSatisfy(cell -> assertThat(cell.pending()).isZero());
		assertThat(matrix.kpis()).extracting(CohortMatrixCell::offset).containsExactly(1, 7);
		assertThat(matrix.kpis().getFirst().fraction()).isEqualTo(0.5);
	}

	static Stream<Arguments> minimumCohortBoundaries() {
		return Stream.of(
			Arguments.of(4, false),
			Arguments.of(5, true));
	}

	@ParameterizedTest
	@MethodSource("minimumCohortBoundaries")
	void cohortBelowTheMinimumIsSuppressedWithoutCells(int minimumCohort, boolean suppressed) {
		seedCohortWithReturns();

		CohortMatrixRow row = row(dayMatrix("exact", 7, minimumCohort), COHORT_DAY);

		assertThat(row.suppressed()).isEqualTo(suppressed);
		if (suppressed) {
			assertThat(row.entrants()).isNull();
			assertThat(row.cells()).isEmpty();
		} else {
			assertThat(row.entrants()).isEqualTo(4L);
			assertThat(row.cells()).isNotEmpty();
		}
	}

	@Test
	void monthlyMatrixReportsOnlyCompletePeriods() {
		seedCohortWithReturns();

		CohortMatrix matrix = query("retention_curve", WINDOW_FROM, "2026-12-10T00:00:00Z",
			matrixJson("month", "exact", 7, 1)).cohortMatrix();

		Set<LocalDate> periodStarts = matrix.rows().stream().map(CohortMatrixRow::periodStart)
			.collect(Collectors.toSet());
		assertThat(periodStarts).containsExactlyInAnyOrder(OCTOBER, NOVEMBER);
		assertThat(row(matrix, OCTOBER).entrants()).isEqualTo(4L);
	}

	@Test
	void averageReturnIntervalIsTheMeanOfEachReturningActorsGaps() {
		seedCohortWithReturns();

		ReturnInterval interval = query("average_return_interval", WINDOW_FROM, WINDOW_TO, "null").returnInterval();

		assertThat(interval.returningActors()).isEqualTo(3L);
		assertThat(interval.averageReturnIntervalMs()).isCloseTo(1.5 * DAY_MILLIS, within(1.0));
	}

	@Test
	void matrixOverTheCellBudgetIsRejected() {
		assertThatThrownBy(() -> query("retention_curve", "2024-01-01T00:00:00Z", "2026-12-01T00:00:00Z",
			matrixJson("day", "exact", 365, 1)))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	private void seedCohortWithReturns() {
		seedActiveDays("actor-one", 0, 1, 3);
		seedActiveDays("actor-two", 0);
		seedActiveDays("actor-three", 0, 2);
		seedActiveDays("actor-four", 0, 1);
		backfillActivityMonths();
	}

	private void seedActiveDays(String actorId, int... dayOffsets) {
		long cohortMillis = COHORT_DAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
		for (int dayOffset : dayOffsets) {
			long at = cohortMillis + dayOffset * DAY_MILLIS;
			ActorFixtures.insertEvent(client, projectId, KIND, "player.join", actorId, at, at + 1_000, "{}");
		}
	}

	private void backfillActivityMonths() {
		LocalDate today = LocalDate.ofInstant(WATERMARK, ZoneOffset.UTC);
		YearMonth lastMonth = YearMonth.from(today);
		for (YearMonth month = YearMonth.from(today.minusDays(RETENTION_DAYS)); !month.isAfter(lastMonth);
			month = month.plusMonths(1)) {
			backfill.backfillUnit(projectId, KIND, month, today);
		}
	}

	private CohortMatrix dayMatrix(String variant, int horizonDays, int minimumCohort) {
		return query("retention_curve", WINDOW_FROM, WINDOW_TO, matrixJson("day", variant, horizonDays, minimumCohort))
			.cohortMatrix();
	}

	private static CohortMatrixRow row(CohortMatrix matrix, LocalDate periodStart) {
		return matrix.rows().stream().filter(row -> row.periodStart().equals(periodStart)).findFirst().orElseThrow();
	}

	private static String matrixJson(String period, String variant, int horizonDays, int minimumCohort) {
		return "{\"period\":\"" + period + "\",\"variant\":\"" + variant + "\",\"horizon_days\":" + horizonDays
			+ ",\"minimum_cohort\":" + minimumCohort + "}";
	}

	private QueryResponse query(String aggregation, String from, String to, String cohortMatrixJson) {
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\"" + from + "\",\"to\":\"" + to
			+ "\",\"aggregation\":\"" + aggregation + "\",\"cohort_matrix\":" + cohortMatrixJson + "}";
		QueryRequest request = mapper.treeToValue(mapper.readTree(json), QueryRequest.class);
		return retention.query(projectId, projects.findById(projectId).orElseThrow(), request);
	}
}
