package cc.fascinated.prism.analytics.query.service;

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
import cc.fascinated.prism.analytics.query.dto.ActivityGridCell;
import cc.fascinated.prism.analytics.query.dto.ActorDistribution;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.common.exception.ApiException;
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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * Covers the session distributions against real ClickHouse: the early drop-off boundary, the half-open window, the
 * activity grid's hour and the window budget.
 */
class ActorDistributionTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final Instant MONDAY_NOON = Instant.parse("2026-10-05T12:00:00Z");
	private static final String WINDOW_FROM = "2026-10-01T00:00:00Z";
	private static final String WINDOW_TO = "2026-10-12T00:00:00Z";
	private static final long TEN_MINUTES_MILLIS = 600_000L;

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

	private ActorDistributionService distributions;
	private UUID projectId;

	@BeforeEach
	void createDistributionService() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		distributions = new ActorDistributionService(actorKinds, snapshots, backfill, packs, runner, queryProperties,
			ingestProperties, clock);
		projectId = seedKindProject();
	}

	@Test
	void earlyDropoffCountsOnlyFirstSessionsShorterThanTenMinutes() {
		publishFirstSession(projectId, "just-under", MONDAY_NOON, TEN_MINUTES_MILLIS - 1);
		publishFirstSession(projectId, "exactly-ten", MONDAY_NOON, TEN_MINUTES_MILLIS);
		publishFirstSession(projectId, "long", MONDAY_NOON, 1_800_000L);
		backfillActivityMonths(projectId);

		ActorDistribution answer = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.status()).isEqualTo("ok");
		assertThat(answer.eligible()).isEqualTo(3L);
		assertThat(answer.dropped()).isEqualTo(1L);
		assertThat(answer.earlyDropoffRate()).isCloseTo(1.0 / 3, within(1e-9));
	}

	@Test
	void firstSessionsAtTheWindowEdgesFollowTheHalfOpenWindow() {
		publishFirstSession(projectId, "inside", MONDAY_NOON, 1_800_000L);
		publishFirstSession(projectId, "at-start", Instant.parse(WINDOW_FROM), 1_800_000L);
		publishFirstSession(projectId, "at-end", Instant.parse(WINDOW_TO), 1_800_000L);
		backfillActivityMonths(projectId);

		ActorDistribution answer = distribution(projectId, "first_session_ms_buckets", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.eligible()).isEqualTo(2L);
		assertThat(answer.counts().stream().mapToLong(Long::longValue).sum()).isEqualTo(2L);
	}

	@Test
	void activityGridCountsTheActorsActiveInEachWeekdayHour() {
		publishFirstSession(projectId, "actor-one", MONDAY_NOON, 3_600_000L);
		publishFirstSession(projectId, "actor-two", MONDAY_NOON, 3_600_000L);
		backfillActivityMonths(projectId);

		ActorDistribution answer = distribution(projectId, "activity_grid", WINDOW_FROM, WINDOW_TO);

		ActivityGridCell mondayNoon = answer.grid().stream()
			.filter(cell -> cell.weekday() == 1 && cell.hour() == 12)
			.findFirst().orElseThrow();
		assertThat(mondayNoon.observedHours()).isEqualTo(1L);
		assertThat(mondayNoon.averageActors()).isEqualTo(2.0);
	}

	@Test
	void anotherProjectsSessionsDoNotChangeTheDistribution() {
		publishFirstSession(projectId, "inside", MONDAY_NOON, TEN_MINUTES_MILLIS - 1);
		backfillActivityMonths(projectId);
		ActorDistribution before = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		UUID otherProject = seedKindProject();
		publishFirstSession(otherProject, "other", MONDAY_NOON, TEN_MINUTES_MILLIS - 1);
		backfillActivityMonths(otherProject);

		ActorDistribution after = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);
		assertThat(after.eligible()).isEqualTo(before.eligible()).isEqualTo(1L);
		assertThat(after.dropped()).isEqualTo(before.dropped()).isEqualTo(1L);
	}

	@Test
	void windowOverTheDistributionBudgetIsRejected() {
		assertThatThrownBy(() -> query(projectId, "early_dropoff", "2026-01-01T00:00:00Z", "2026-12-01T00:00:00Z"))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	private ActorDistribution distribution(UUID project, String measure, String from, String to) {
		return query(project, measure, from, to).distribution();
	}

	private QueryResponse query(UUID project, String measure, String from, String to) {
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\"" + from + "\",\"to\":\"" + to
			+ "\",\"distribution\":{\"measure\":\"" + measure + "\"}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		return distributions.query(project, projects.findById(project).orElseThrow(), request);
	}

	/**
	 * Creates a project with the kind enabled and its rules published, so the distribution answers can read it.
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
			""", project, KIND, mapper.writeValueAsString(rules), Timestamp.from(HISTORY),
			Timestamp.from(WATERMARK), Timestamp.from(WATERMARK));
		activityNames.publish(project, KIND, 1, rules);
		return project;
	}

	/**
	 * Stores the actor's first session as published at revision 1, starting at the given instant and closed after the
	 * given length.
	 */
	private void publishFirstSession(UUID project, String actorId, Instant start, long lengthMillis) {
		long startMillis = start.toEpochMilli();
		SessionInterval visit = SessionFixtures.quitSession(startMillis - SessionFixtures.BASE,
			startMillis + lengthMillis - SessionFixtures.BASE);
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
}
