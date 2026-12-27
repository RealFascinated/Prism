package cc.fascinated.prism.analytics.query.service.actor;

import static cc.fascinated.prism.support.Problems.assertApiError;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparison;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Covers the segment comparison against real ClickHouse: which actors fall in each group, the return and connected time
 * read from the baseline, the split site, the sample floor, the immature outcome day and project isolation.
 */
class SegmentComparisonTests extends ActorAnswerTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final String BASELINE_DAY = "2026-10-05";
	private static final String JOIN = "player.join";
	private static final String VOTE = "player.vote";
	private static final long HOUR_MILLIS = 3_600_000L;

	private SegmentComparisonService comparisons;
	private UUID projectId;

	@BeforeEach
	void createComparisonService() {
		comparisons = new SegmentComparisonService(actorKinds, packs, runner, queryProperties, coverage(),
			(resolvedProject, resolvedServer) -> Optional.empty());
		projectId = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND, RETENTION_DAYS,
			HISTORY, WATERMARK);
	}

	@Test
	void comparesReturnAndConnectedTimeOfMatchedAndUnmatchedActors() {
		for (int index = 0; index < 20; index++) {
			String actorId = "matched-" + index;
			join(projectId, actorId, "2026-10-05T09:00:00Z");
			vote(projectId, actorId, "2026-10-05T12:00:00Z", "main");
			if (index < 10) {
				join(projectId, actorId, "2026-10-12T09:00:00Z");
			}
			publishSession(projectId, actorId, "2026-10-07T10:00:00Z");
		}
		for (int index = 0; index < 22; index++) {
			String actorId = "unmatched-" + index;
			join(projectId, actorId, "2026-10-05T09:00:00Z");
			if (index < 4) {
				join(projectId, actorId, "2026-10-12T09:00:00Z");
			}
		}
		// A vote after the baseline day never moves an actor into the matched group.
		vote(projectId, "unmatched-0", "2026-10-08T09:00:00Z", "main");
		// Another project's events with the same actor IDs change neither group.
		UUID otherProject = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
		join(otherProject, "matched-0", "2026-10-05T09:00:00Z");
		vote(otherProject, "unmatched-1", "2026-10-05T12:00:00Z", "main");
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		SegmentComparison answer = compare(projectId, BASELINE_DAY, "main");

		assertThat(answer.status()).isEqualTo("ok");
		SegmentComparison.Group matched = group(answer, "matched");
		assertThat(matched.size()).isEqualTo(20L);
		assertThat(matched.returned()).isEqualTo(10L);
		assertThat(matched.returnRate()).isEqualTo(0.5);
		assertThat(matched.meanConnectedMs()).isEqualTo(HOUR_MILLIS);
		SegmentComparison.Group unmatched = group(answer, "unmatched");
		assertThat(unmatched.size()).isEqualTo(22L);
		assertThat(unmatched.returned()).isEqualTo(4L);
		assertThat(unmatched.returnRate()).isCloseTo(4.0 / 22, org.assertj.core.api.Assertions.within(1e-9));
		assertThat(unmatched.meanConnectedMs()).isZero();
	}

	@Test
	void siteEqualityLeavesOtherSitesUnmatchedAndSuppressesSmallGroups() {
		for (int index = 0; index < 20; index++) {
			join(projectId, "main-" + index, "2026-10-05T09:00:00Z");
			vote(projectId, "main-" + index, "2026-10-05T12:00:00Z", "main");
		}
		join(projectId, "other-site", "2026-10-05T09:00:00Z");
		vote(projectId, "other-site", "2026-10-05T12:00:00Z", "other");
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		SegmentComparison answer = compare(projectId, BASELINE_DAY, "main");

		assertThat(group(answer, "matched").size()).isEqualTo(20L);
		SegmentComparison.Group unmatched = group(answer, "unmatched");
		assertThat(unmatched.size()).isEqualTo(1L);
		assertThat(unmatched.status()).isEqualTo("suppressed");
		assertThat(unmatched.returned()).isNull();
		assertThat(unmatched.returnRate()).isNull();
		assertThat(unmatched.meanConnectedMs()).isNull();
	}

	@Test
	void outcomeDayStillInProgressReportsNoGroups() {
		join(projectId, "early-actor", "2026-12-05T09:00:00Z");
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);

		SegmentComparison answer = compare(projectId, "2026-12-05", null);

		assertThat(answer.status()).isEqualTo("immature");
		assertThat(answer.groups()).isEmpty();
	}

	@Test
	void baselineDayMustBeAUtcDayAndTheSplitNeedsItsValueWithItsProperty() {
		assertApiError(() -> compare(projectId, "2026-13-40", null), "invalid_query");
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"segment_comparison\":{\"baseline_day\":\""
			+ BASELINE_DAY + "\",\"baseline\":{\"event_name\":\"" + JOIN + "\"},\"split\":{\"event_name\":\"" + VOTE
			+ "\",\"property\":\"site\"}}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		assertApiError(() -> comparisons.query(projectId, projects.findById(projectId).orElseThrow(), request), "invalid_query");
	}

	private SegmentComparison compare(UUID project, String baselineDay, String splitSite) {
		String split = splitSite == null
			? "{\"event_name\":\"" + VOTE + "\"}"
			: "{\"event_name\":\"" + VOTE + "\",\"property\":\"site\",\"value\":\"" + splitSite + "\"}";
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"segment_comparison\":{\"baseline_day\":\""
			+ baselineDay + "\",\"baseline\":{\"event_name\":\"" + JOIN + "\"},\"split\":" + split + "}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		return comparisons.query(project, projects.findById(project).orElseThrow(), request).segmentComparison();
	}

	private static SegmentComparison.Group group(SegmentComparison answer, String name) {
		return answer.groups().stream().filter(candidate -> candidate.group().equals(name)).findFirst().orElseThrow();
	}

	private void join(UUID project, String actorId, String at) {
		insertEvent(project, JOIN, actorId, at, "{}");
	}

	private void vote(UUID project, String actorId, String at, String site) {
		insertEvent(project, VOTE, actorId, at, "{\"site\":\"" + site + "\"}");
	}

	private void insertEvent(UUID project, String eventName, String actorId, String at, String properties) {
		long timestamp = Instant.parse(at).toEpochMilli();
		ActorFixtures.insertEvent(client, project, KIND, eventName, actorId, timestamp, timestamp + 1_000L, properties);
	}

	/**
	 * Publishes one session of an hour that starts on the given instant, as revision 1.
	 */
	private void publishSession(UUID project, String actorId, String start) {
		SessionFixtures.publishQuitSession(client, project, KIND, actorId, Instant.parse(start).toEpochMilli(),
			HOUR_MILLIS, WATERMARK.toEpochMilli());
	}
}
