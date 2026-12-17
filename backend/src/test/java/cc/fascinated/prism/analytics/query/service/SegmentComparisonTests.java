package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.SegmentComparison;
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
 * Covers the segment comparison against real ClickHouse: which actors fall in each group, the return and connected time
 * read from the baseline, the split site, the sample floor, the immature outcome day and project isolation.
 */
class SegmentComparisonTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final String BASELINE_DAY = "2026-10-05";
	private static final String JOIN = "player.join";
	private static final String VOTE = "player.vote";
	private static final long HOUR_MILLIS = 3_600_000L;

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

	private SegmentComparisonService comparisons;
	private UUID projectId;

	@BeforeEach
	void createComparisonService() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		ActorAnswerCoverageResolver coverage = new ActorAnswerCoverageResolver(snapshots, backfill, ingestProperties,
			queryProperties, clock);
		comparisons = new SegmentComparisonService(actorKinds, packs, runner, queryProperties, coverage,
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
		assertThatThrownBy(() -> compare(projectId, "2026-13-40", null))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"segment_comparison\":{\"baseline_day\":\""
			+ BASELINE_DAY + "\",\"baseline\":{\"event_name\":\"" + JOIN + "\"},\"split\":{\"event_name\":\"" + VOTE
			+ "\",\"property\":\"site\"}}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		assertThatThrownBy(() -> comparisons.query(projectId, projects.findById(projectId).orElseThrow(), request))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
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
		long startMillis = Instant.parse(start).toEpochMilli();
		SessionInterval visit = SessionFixtures.quitSession(startMillis - SessionFixtures.BASE,
			startMillis + HOUR_MILLIS - SessionFixtures.BASE);
		SessionDiff.Target target = new SessionDiff.Target(project, KIND, actorId, 1L, SessionFixtures.RETENTION_DAYS,
			WATERMARK.toEpochMilli());
		SessionFixtures.insertStoredSessions(client, SessionDiff.diff(target, List.of(visit), List.of()));
	}
}
