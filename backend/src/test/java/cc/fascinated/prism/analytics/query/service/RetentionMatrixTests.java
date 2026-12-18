package cc.fascinated.prism.analytics.query.service;

import static cc.fascinated.prism.support.SessionFixtures.quitSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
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
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
	/** Monday 2026-10-05, the start of the week that holds {@link #COHORT_DAY}. */
	private static final LocalDate WEEK_OF_OCT_5 = LocalDate.of(2026, 10, 5);
	private static final LocalDate WEEK_OF_OCT_12 = LocalDate.of(2026, 10, 12);
	private static final LocalDate WEEK_OF_OCT_19 = LocalDate.of(2026, 10, 19);
	/** The window ends on 2026-10-21, so the week of 2026-10-19 is not complete. */
	private static final String WEEKLY_TO = "2026-10-22T00:00:00Z";
	private static final LocalDate PENDING_COHORT_DAY = LocalDate.of(2026, 12, 1);
	private static final String PENDING_FROM = "2026-12-01T00:00:00Z";
	private static final String PENDING_TO = "2026-12-10T00:00:00Z";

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
	void createRetentionService() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		retention = new ActorRetentionService(actorKinds, snapshots, backfill, packs, runner, queryProperties,
			ingestProperties, clock, (resolvedProject, resolvedServer) -> Optional.empty());
		projectId = seedKindProject();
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

	@Test
	void wholePendingD30CohortReportsNullKpiAndEveryActorIsPending() {
		seedActiveDays(projectId, "late-one", PENDING_COHORT_DAY, 0);
		seedActiveDays(projectId, "late-two", PENDING_COHORT_DAY, 0);
		seedActiveDays(projectId, "late-three", PENDING_COHORT_DAY, 0, 2);
		backfillActivityMonths(projectId);

		CohortMatrix matrix = query(projectId, "retention_curve", PENDING_FROM, PENDING_TO,
			matrixJson("day", "exact", 30, 1)).cohortMatrix();

		CohortMatrixRow row = row(matrix, PENDING_COHORT_DAY);
		assertThat(row.entrants()).isEqualTo(3L);
		for (CohortMatrixCell cell : row.cells()) {
			assertThat(cell.returned() + cell.lost() + cell.pending()).isEqualTo(row.entrants());
		}
		CohortMatrixCell thirtyDays = row.cells().get(30);
		assertThat(thirtyDays.pending()).isEqualTo(3L);
		assertThat(thirtyDays.fraction()).isNull();
		CohortMatrixCell kpi = matrix.kpis().stream().filter(cell -> cell.offset() == 30).findFirst().orElseThrow();
		assertThat(kpi.pending()).isEqualTo(3L);
		assertThat(kpi.fraction()).isNull();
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
	void weeklyCohortsStartOnMondayAndOnlyCompleteWeeksAreReported() {
		seedActiveDays(projectId, "week-monday", WEEK_OF_OCT_5, 0);
		seedActiveDays(projectId, "week-sunday", WEEK_OF_OCT_5.plusDays(6), 0);
		seedActiveDays(projectId, "next-monday", WEEK_OF_OCT_12, 0);
		seedActiveDays(projectId, "incomplete-week", WEEK_OF_OCT_19, 0);
		backfillActivityMonths(projectId);

		CohortMatrix matrix = query(projectId, "retention_curve", WINDOW_FROM, WEEKLY_TO,
			matrixJson("week", "exact", 7, 1)).cohortMatrix();

		assertThat(matrix.rows().stream().map(CohortMatrixRow::periodStart).distinct())
			.containsExactly(WEEK_OF_OCT_5, WEEK_OF_OCT_12);
		assertThat(row(matrix, WEEK_OF_OCT_5).entrants()).isEqualTo(2L);
		assertThat(row(matrix, WEEK_OF_OCT_12).entrants()).isEqualTo(1L);
	}

	@Test
	void anotherProjectWithTheSameActorsLeavesTheAnswerUnchanged() {
		seedCohortWithReturns(projectId);
		CohortMatrixRow before = row(dayMatrix("exact", 7, 1), COHORT_DAY);

		UUID otherProject = seedKindProject();
		seedCohortWithReturns(otherProject);

		CohortMatrixRow after = row(dayMatrix("exact", 7, 1), COHORT_DAY);
		assertThat(after.entrants()).isEqualTo(4L).isEqualTo(before.entrants());
		assertThat(after.cells()).isEqualTo(before.cells());
		assertThat(row(dayMatrix(otherProject, "exact", 7, 1), COHORT_DAY).entrants()).isEqualTo(4L);
	}

	@Test
	void droppedOffGroupsFollowTheFirstClosedNetworkSession() {
		long cohortStart = COHORT_DAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
		seedActiveDays(projectId, "quick-quitter", COHORT_DAY, 0);
		publishFirstSession(projectId, "quick-quitter", cohortStart, 599_999L);
		seedActiveDays(projectId, "exact-threshold", COHORT_DAY, 0);
		publishFirstSession(projectId, "exact-threshold", cohortStart, 600_000L);
		seedActiveDays(projectId, "no-session", COHORT_DAY, 0);
		backfillActivityMonths(projectId);

		CohortMatrix matrix = query(projectId, "retention_curve", WINDOW_FROM, WINDOW_TO,
			matrixJson("day", "exact", 7, 1, "dropped_off")).cohortMatrix();

		assertThat(matrix.rows().stream().filter(row -> row.periodStart().equals(COHORT_DAY))
			.map(CohortMatrixRow::group)).containsExactlyInAnyOrder("dropped", "stayed", "unknown");
		assertThat(group(matrix, COHORT_DAY, "dropped").entrants()).isEqualTo(1L);
		assertThat(group(matrix, COHORT_DAY, "stayed").entrants()).isEqualTo(1L);
		assertThat(group(matrix, COHORT_DAY, "unknown").entrants()).isEqualTo(1L);
	}

	@Test
	void regressionDroppedOffUsesConnectedTimeAndNeverSkipsACensoredFirstSession() {
		long cohortStart = COHORT_DAY.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
		long minute = 60_000L;
		seedActiveDays(projectId, "gapped", COHORT_DAY, 0);
		publishSession(projectId, "gapped", false, cohortStart, cohortStart + 20 * minute,
			List.of(new TimeRanges.Range(cohortStart, cohortStart + 4 * minute),
				new TimeRanges.Range(cohortStart + 16 * minute, cohortStart + 20 * minute)));
		seedActiveDays(projectId, "censored-first", COHORT_DAY, 0);
		publishSession(projectId, "censored-first", true, cohortStart, cohortStart + 2 * minute,
			List.of(new TimeRanges.Range(cohortStart, cohortStart + 2 * minute)));
		publishSession(projectId, "censored-first", false, cohortStart + 60 * minute, cohortStart + 90 * minute,
			List.of(new TimeRanges.Range(cohortStart + 60 * minute, cohortStart + 90 * minute)));
		backfillActivityMonths(projectId);

		CohortMatrix matrix = query(projectId, "retention_curve", WINDOW_FROM, WINDOW_TO,
			matrixJson("day", "exact", 7, 1, "dropped_off")).cohortMatrix();

		assertThat(group(matrix, COHORT_DAY, "dropped").entrants()).isEqualTo(1L);
		assertThat(group(matrix, COHORT_DAY, "unknown").entrants()).isEqualTo(1L);
		assertThat(matrix.rows().stream().filter(row -> row.periodStart().equals(COHORT_DAY))
			.map(CohortMatrixRow::group)).doesNotContain("stayed");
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

	/**
	 * Creates a project with the kind enabled and its rules published, so the retention answers can read it.
	 *
	 * @return the new project's id
	 */
	private UUID seedKindProject() {
		UUID project = ProjectFixtures.seedProject(jdbcTemplate, RETENTION_DAYS, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", project);
		ActorRules rules = packs.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("""
			INSERT INTO actor_kinds (project_id, kind, rules, published_revision, history_from, receipt_until, built_at)
			VALUES (?, ?, CAST(? AS jsonb), 1, ?, ?, ?)
			""", project, KIND, mapper.writeValueAsString(rules), Timestamp.from(HISTORY), Timestamp.from(WATERMARK),
			Timestamp.from(WATERMARK));
		activityNames.publish(project, KIND, 1, rules);
		return project;
	}

	private void seedCohortWithReturns() {
		seedCohortWithReturns(projectId);
	}

	private void seedCohortWithReturns(UUID project) {
		seedActiveDays(project, "actor-one", COHORT_DAY, 0, 1, 3);
		seedActiveDays(project, "actor-two", COHORT_DAY, 0);
		seedActiveDays(project, "actor-three", COHORT_DAY, 0, 2);
		seedActiveDays(project, "actor-four", COHORT_DAY, 0, 1);
		backfillActivityMonths(project);
	}

	/**
	 * Writes one player.join per listed day offset, each at noon UTC of the anchor day plus the offset.
	 */
	private void seedActiveDays(UUID project, String actorId, LocalDate anchorDay, int... dayOffsets) {
		long anchorMillis = anchorDay.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
		for (int dayOffset : dayOffsets) {
			long at = anchorMillis + dayOffset * DAY_MILLIS;
			ActorFixtures.insertEvent(client, project, KIND, "player.join", actorId, at, at + 1_000, "{}");
		}
	}

	/**
	 * Stores the actor's first session as published at revision 1, closed by a quit of the given length.
	 */
	private void publishFirstSession(UUID project, String actorId, long startMillis, long lengthMillis) {
		SessionInterval visit = quitSession(startMillis - SessionFixtures.BASE,
			startMillis + lengthMillis - SessionFixtures.BASE);
		SessionDiff.Target target = new SessionDiff.Target(project, KIND, actorId, 1L, SessionFixtures.RETENTION_DAYS,
			WATERMARK.toEpochMilli());
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target, List.of(visit), List.of()));
	}

	private void publishSession(UUID project, String actorId, boolean leftCensored, long startMillis, long endMillis,
		List<TimeRanges.Range> connectedRanges) {
		SessionInterval visit = new SessionInterval("join", SessionInterval.Scope.ACTOR, "", startMillis, endMillis,
			connectedRanges, List.of(), SessionInterval.CloseReason.QUIT, leftCensored, 0L, Map.of("label", "main"),
			List.of());
		SessionDiff.Target target = new SessionDiff.Target(project, KIND, actorId, 1L, SessionFixtures.RETENTION_DAYS,
			WATERMARK.toEpochMilli());
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target, List.of(visit), List.of()));
	}

	private void backfillActivityMonths(UUID project) {
		LocalDate today = LocalDate.ofInstant(WATERMARK, ZoneOffset.UTC);
		YearMonth lastMonth = YearMonth.from(today);
		for (YearMonth month = YearMonth.from(today.minusDays(RETENTION_DAYS)); !month.isAfter(lastMonth);
			month = month.plusMonths(1)) {
			backfill.backfillUnit(project, KIND, month, today);
		}
	}

	private CohortMatrix dayMatrix(String variant, int horizonDays, int minimumCohort) {
		return dayMatrix(projectId, variant, horizonDays, minimumCohort);
	}

	private CohortMatrix dayMatrix(UUID project, String variant, int horizonDays, int minimumCohort) {
		return query(project, "retention_curve", WINDOW_FROM, WINDOW_TO,
			matrixJson("day", variant, horizonDays, minimumCohort)).cohortMatrix();
	}

	private static CohortMatrixRow row(CohortMatrix matrix, LocalDate periodStart) {
		return matrix.rows().stream().filter(row -> row.periodStart().equals(periodStart)).findFirst().orElseThrow();
	}

	private static CohortMatrixRow group(CohortMatrix matrix, LocalDate periodStart, String group) {
		return matrix.rows().stream()
			.filter(row -> row.periodStart().equals(periodStart) && row.group().equals(group))
			.findFirst().orElseThrow();
	}

	private static String matrixJson(String period, String variant, int horizonDays, int minimumCohort) {
		return matrixJson(period, variant, horizonDays, minimumCohort, null);
	}

	private static String matrixJson(String period, String variant, int horizonDays, int minimumCohort, String split) {
		return "{\"period\":\"" + period + "\",\"variant\":\"" + variant + "\",\"horizon_days\":" + horizonDays
			+ ",\"minimum_cohort\":" + minimumCohort + (split == null ? "" : ",\"split\":\"" + split + "\"") + "}";
	}

	private QueryResponse query(String aggregation, String from, String to, String cohortMatrixJson) {
		return query(projectId, aggregation, from, to, cohortMatrixJson);
	}

	private QueryResponse query(UUID project, String aggregation, String from, String to, String cohortMatrixJson) {
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\"" + from + "\",\"to\":\"" + to
			+ "\",\"aggregation\":\"" + aggregation + "\",\"cohort_matrix\":" + cohortMatrixJson + "}";
		QueryRequest request = mapper.treeToValue(mapper.readTree(json), QueryRequest.class);
		return retention.query(project, projects.findById(project).orElseThrow(), request);
	}
}
