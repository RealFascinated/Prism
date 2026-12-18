package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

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
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.SessionFixtures;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * Covers the session distributions and the event distributions against real ClickHouse: the early drop-off boundary, the
 * half-open window, the activity grid's hour, the window budget, per-actor event counts and streaks.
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
		ActorAnswerCoverageResolver coverage = new ActorAnswerCoverageResolver(snapshots, backfill, ingestProperties,
			queryProperties, clock);
		distributions = new ActorDistributionService(actorKinds, packs, runner, queryProperties, coverage,
			(resolvedProject, resolvedServer) -> Optional.empty());
		projectId = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
	}

	@Test
	void earlyDropoffCountsOnlyFirstSessionsShorterThanTenMinutes() {
		publishFirstSession(projectId, "just-under", MONDAY_NOON, TEN_MINUTES_MILLIS - 1);
		publishFirstSession(projectId, "exactly-ten", MONDAY_NOON, TEN_MINUTES_MILLIS);
		publishFirstSession(projectId, "long", MONDAY_NOON, 1_800_000L);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		ActorDistribution answer = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.status()).isEqualTo("ok");
		assertThat(answer.eligible()).isEqualTo(3L);
		assertThat(answer.dropped()).isEqualTo(1L);
		assertThat(answer.earlyDropoffRate()).isCloseTo(1.0 / 3, within(1e-9));
	}

	@Test
	void regressionZeroLengthFirstSessionIsNotItsOwnSecondSession() {
		publishFirstSession(projectId, "blip", MONDAY_NOON, 0L);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		ActorDistribution answer = distribution(projectId, "second_session_gap_ms", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.eligible()).isEqualTo(1L);
		assertThat(answer.noSecond()).isEqualTo(1L);
		assertThat(answer.counts().stream().mapToLong(Long::longValue).sum()).isZero();
	}

	@Test
	void firstSessionsAtTheWindowEdgesFollowTheHalfOpenWindow() {
		publishFirstSession(projectId, "inside", MONDAY_NOON, 1_800_000L);
		publishFirstSession(projectId, "at-start", Instant.parse(WINDOW_FROM), 1_800_000L);
		publishFirstSession(projectId, "at-end", Instant.parse(WINDOW_TO), 1_800_000L);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		ActorDistribution answer = distribution(projectId, "first_session_ms_buckets", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.eligible()).isEqualTo(2L);
		assertThat(answer.counts().stream().mapToLong(Long::longValue).sum()).isEqualTo(2L);
	}

	@Test
	void activityGridCountsTheActorsActiveInEachWeekdayHour() {
		publishFirstSession(projectId, "actor-one", MONDAY_NOON, 3_600_000L);
		publishFirstSession(projectId, "actor-two", MONDAY_NOON, 3_600_000L);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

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
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);
		ActorDistribution before = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		UUID otherProject = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
		publishFirstSession(otherProject, "other", MONDAY_NOON, TEN_MINUTES_MILLIS - 1);
		ActorKindFixtures.backfillActivityMonths(backfill, otherProject, KIND, RETENTION_DAYS, WATERMARK);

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

	@Test
	void eventCountBucketsTotalTheActorsThatSentTheEvent() {
		insertVote(projectId, "twice-same-day", "2026-10-05T09:00:00Z");
		insertVote(projectId, "twice-same-day", "2026-10-05T18:00:00Z");
		insertVote(projectId, "once", "2026-10-06T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-01T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-02T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-09T09:00:00Z");
		UUID otherProject = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
		insertVote(otherProject, "once", "2026-10-06T09:00:00Z");
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		ActorDistribution answer = eventDistribution(projectId, "event_count_per_actor_buckets", "player.vote");

		assertThat(answer.eligible()).isEqualTo(3L);
		assertThat(answer.counts()).containsExactly(1L, 1L, 1L, 0L, 0L, 0L);
	}

	@Test
	void eventStreakBucketsBreakTheRunOnAMissedDay() {
		insertVote(projectId, "broken-streak", "2026-10-01T09:00:00Z");
		insertVote(projectId, "broken-streak", "2026-10-02T09:00:00Z");
		insertVote(projectId, "broken-streak", "2026-10-03T09:00:00Z");
		insertVote(projectId, "broken-streak", "2026-10-05T09:00:00Z");
		insertVote(projectId, "single-gap", "2026-10-01T09:00:00Z");
		insertVote(projectId, "single-gap", "2026-10-03T09:00:00Z");
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		ActorDistribution answer = eventDistribution(projectId, "event_streak_days_buckets", "player.vote");

		assertThat(answer.eligible()).isEqualTo(2L);
		assertThat(answer.counts()).containsExactly(1L, 1L, 0L, 0L, 0L, 0L);
	}

	@Test
	void eventNameIsRequiredByEventMeasuresAndRejectedByOthers() {
		assertThatThrownBy(() -> eventDistribution(projectId, "event_streak_days_buckets", null))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
		assertThatThrownBy(() -> eventDistribution(projectId, "early_dropoff", "player.vote"))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	private ActorDistribution eventDistribution(UUID project, String measure, String eventName) {
		String eventField = eventName == null ? "" : ",\"event_name\":\"" + eventName + "\"";
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\"" + WINDOW_FROM
			+ "\",\"to\":\"" + WINDOW_TO + "\",\"distribution\":{\"measure\":\"" + measure + "\"" + eventField + "}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		return distributions.query(project, projects.findById(project).orElseThrow(), request).distribution();
	}

	private void insertVote(UUID project, String actorId, String at) {
		long timestamp = Instant.parse(at).toEpochMilli();
		ActorFixtures.insertEvent(client, project, KIND, "player.vote", actorId, timestamp, timestamp + 1_000L,
			"{\"site\":\"main\"}");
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

}
