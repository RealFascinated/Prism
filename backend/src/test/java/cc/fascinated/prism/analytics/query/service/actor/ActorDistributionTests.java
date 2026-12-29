package cc.fascinated.prism.analytics.query.service.actor;

import static cc.fascinated.prism.support.Problems.assertApiError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.activity.ActivityGridCell;
import cc.fascinated.prism.analytics.query.dto.actor.ActorDistribution;
import cc.fascinated.prism.support.ActorFixtures;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Covers the session distributions and the event distributions against real ClickHouse: the early drop-off boundary, the
 * half-open window, the activity grid's hour, the window budget, per-actor event counts and streaks.
 */
class ActorDistributionTests extends ActorAnswerTestBase {

	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final Instant MONDAY_NOON = Instant.parse("2026-10-05T12:00:00Z");
	private static final String WINDOW_FROM = "2026-10-01T00:00:00Z";
	private static final String WINDOW_TO = "2026-10-12T00:00:00Z";
	private static final long TEN_MINUTES_MILLIS = 600_000L;

	private ActorDistributionService distributions;
	private UUID projectId;

	@BeforeEach
	void createDistributionService() {
		distributions = new ActorDistributionService(actorKinds, runner, presenceReader, countReader, queryProperties,
			coverage());
		projectId = seedKind(RETENTION_DAYS, HISTORY);
	}

	@Test
	void earlyDropoffCountsOnlyFirstSessionsShorterThanTenMinutes() {
		ActorFixtures.insertVisit(client, projectId, KIND, "just-under", MONDAY_NOON.toEpochMilli(), TEN_MINUTES_MILLIS - 1);
		ActorFixtures.insertVisit(client, projectId, KIND, "exactly-ten", MONDAY_NOON.toEpochMilli(), TEN_MINUTES_MILLIS);
		ActorFixtures.insertVisit(client, projectId, KIND, "long", MONDAY_NOON.toEpochMilli(), 1_800_000L);
		publish(projectId);

		ActorDistribution answer = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.status()).isEqualTo("ok");
		assertThat(answer.eligible()).isEqualTo(3L);
		assertThat(answer.dropped()).isEqualTo(1L);
		assertThat(answer.earlyDropoffRate()).isCloseTo(1.0 / 3, within(1e-9));
	}

	@Test
	void regressionZeroLengthFirstSessionIsNotItsOwnSecondSession() {
		long joinedAt = MONDAY_NOON.toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, KIND, "network.join", "blip", joinedAt, joinedAt, "{}");
		publish(projectId);

		ActorDistribution answer = distribution(projectId, "second_session_gap_ms", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.eligible()).isEqualTo(1L);
		assertThat(answer.noSecond()).isEqualTo(1L);
		assertThat(answer.counts().stream().mapToLong(Long::longValue).sum()).isZero();
	}

	@Test
	void firstSessionsAtTheWindowEdgesFollowTheHalfOpenWindow() {
		ActorFixtures.insertVisit(client, projectId, KIND, "inside", MONDAY_NOON.toEpochMilli(), 1_800_000L);
		ActorFixtures.insertVisit(client, projectId, KIND, "at-start", Instant.parse(WINDOW_FROM).toEpochMilli(), 1_800_000L);
		ActorFixtures.insertVisit(client, projectId, KIND, "at-end", Instant.parse(WINDOW_TO).toEpochMilli(), 1_800_000L);
		publish(projectId);

		ActorDistribution answer = distribution(projectId, "first_session_ms_buckets", WINDOW_FROM, WINDOW_TO);

		assertThat(answer.eligible()).isEqualTo(2L);
		assertThat(answer.counts().stream().mapToLong(Long::longValue).sum()).isEqualTo(2L);
	}

	@Test
	void activityGridCountsTheActorsActiveInEachWeekdayHour() {
		ActorFixtures.insertVisit(client, projectId, KIND, "actor-one", MONDAY_NOON.toEpochMilli(), 3_600_000L);
		ActorFixtures.insertVisit(client, projectId, KIND, "actor-two", MONDAY_NOON.toEpochMilli(), 3_600_000L);
		publish(projectId);

		ActorDistribution answer = distribution(projectId, "activity_grid", WINDOW_FROM, WINDOW_TO);

		ActivityGridCell mondayNoon = answer.grid().stream()
			.filter(cell -> cell.weekday() == 1 && cell.hour() == 12)
			.findFirst().orElseThrow();
		assertThat(mondayNoon.observedHours()).isEqualTo(1L);
		assertThat(mondayNoon.averageActors()).isEqualTo(2.0);
	}

	@Test
	void anotherProjectsSessionsDoNotChangeTheDistribution() {
		ActorFixtures.insertVisit(client, projectId, KIND, "inside", MONDAY_NOON.toEpochMilli(), TEN_MINUTES_MILLIS - 1);
		publish(projectId);
		ActorDistribution before = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);

		UUID otherProject = seedKind(RETENTION_DAYS, HISTORY);
		ActorFixtures.insertVisit(client, otherProject, KIND, "other", MONDAY_NOON.toEpochMilli(), TEN_MINUTES_MILLIS - 1);
		publish(otherProject);

		ActorDistribution after = distribution(projectId, "early_dropoff", WINDOW_FROM, WINDOW_TO);
		assertThat(after.eligible()).isEqualTo(before.eligible()).isEqualTo(1L);
		assertThat(after.dropped()).isEqualTo(before.dropped()).isEqualTo(1L);
	}

	@Test
	void windowOverTheDistributionBudgetIsRejected() {
		assertApiError(() -> query(projectId, "early_dropoff", "2026-01-01T00:00:00Z", "2026-12-01T00:00:00Z"), "invalid_query");
	}

	@Test
	void eventCountBucketsTotalTheActorsThatSentTheEvent() {
		insertVote(projectId, "twice-same-day", "2026-10-05T09:00:00Z");
		insertVote(projectId, "twice-same-day", "2026-10-05T18:00:00Z");
		insertVote(projectId, "once", "2026-10-06T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-01T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-02T09:00:00Z");
		insertVote(projectId, "three-days", "2026-10-09T09:00:00Z");
		UUID otherProject = seedKind(RETENTION_DAYS, HISTORY);
		insertVote(otherProject, "once", "2026-10-06T09:00:00Z");
		publish(projectId);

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
		publish(projectId);

		ActorDistribution answer = eventDistribution(projectId, "event_streak_days_buckets", "player.vote");

		assertThat(answer.eligible()).isEqualTo(2L);
		assertThat(answer.counts()).containsExactly(1L, 1L, 0L, 0L, 0L, 0L);
	}

	@Test
	void eventNameIsRequiredByEventMeasuresAndRejectedByOthers() {
		assertApiError(() -> eventDistribution(projectId, "event_streak_days_buckets", null), "invalid_query");
		assertApiError(() -> eventDistribution(projectId, "early_dropoff", "player.vote"), "invalid_query");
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
}
