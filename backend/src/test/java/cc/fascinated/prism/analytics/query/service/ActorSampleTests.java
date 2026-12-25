package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.ActorSample;
import cc.fascinated.prism.analytics.query.dto.ActorSample.ActorSampleGroup;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * Covers the numeric sample against real ClickHouse: the acquisition grouping with its Unknown group, and the rejection
 * of a property the pack does not declare as a number.
 */
class ActorSampleTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-10-01T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final Instant MONDAY_NOON = Instant.parse("2026-10-05T12:00:00Z");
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

	private ActorSampleService samples;
	private UUID projectId;

	@BeforeEach
	void createSampleService() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		ActorAnswerCoverageResolver coverage = new ActorAnswerCoverageResolver(snapshots, backfill, ingestProperties,
			queryProperties, clock);
		samples = new ActorSampleService(actorKinds, packs, runner, queryProperties, coverage,
			(resolvedProject, resolvedServer) -> Optional.empty());
		projectId = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
	}

	@Test
	void sampleGroupsPingByCountryAndKeepsActorsWithoutACountryInUnknown() {
		long received = MONDAY_NOON.plusSeconds(60).toEpochMilli();
		ActorFixtures.seedFirstTouch(client, projectId, KIND, "country", "german", true, "DE", MONDAY_NOON.toEpochMilli());
		ActorFixtures.seedFirstTouch(client, projectId, KIND, "country", "american", true, "US", MONDAY_NOON.toEpochMilli());
		for (long ping : List.of(10L, 20L, 30L)) {
			ActorFixtures.insertEvent(client, projectId, KIND, "player.heartbeat", "german",
				MONDAY_NOON.toEpochMilli(), received, "{\"ping_ms\":" + ping + "}");
		}
		ActorFixtures.insertEvent(client, projectId, KIND, "player.heartbeat", "american",
			MONDAY_NOON.toEpochMilli(), received, "{\"ping_ms\":100}");
		ActorFixtures.insertEvent(client, projectId, KIND, "player.heartbeat", "nobody-recorded",
			MONDAY_NOON.toEpochMilli(), received, "{\"ping_ms\":50}");

		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);
		ActorSample answer = sample(projectId, "player.heartbeat", "ping_ms", "country").sample();

		assertThat(answer.status()).isEqualTo("ok");
		ActorSampleGroup german = group(answer, "DE");
		assertThat(german.actors()).isEqualTo(1L);
		assertThat(german.samples()).isEqualTo(3L);
		assertThat(german.p50()).isCloseTo(20.0, within(1e-9));
		assertThat(group(answer, "US").samples()).isEqualTo(1L);
		ActorSampleGroup unknown = group(answer, null);
		assertThat(unknown.actors()).isEqualTo(1L);
		assertThat(unknown.samples()).isEqualTo(1L);
		assertThat(answer.truncated()).isFalse();
	}

	@Test
	void regressionSampleKeepsTheLargestGroupsAndTheUnknownGroupWhenThereAreTooMany() {
		long received = MONDAY_NOON.plusSeconds(60).toEpochMilli();
		int groupCount = queryProperties.maxGroups() + 2;
		List<ActorFixtures.FirstTouchRow> firstTouches = new ArrayList<>();
		List<ActorFixtures.EventRow> heartbeats = new ArrayList<>();
		for (int index = 0; index < groupCount; index++) {
			String actor = "actor-" + index;
			firstTouches.add(new ActorFixtures.FirstTouchRow(actor, true, "C" + index, MONDAY_NOON.toEpochMilli()));
			for (int sample = 0; sample <= index; sample++) {
				heartbeats.add(new ActorFixtures.EventRow(actor, MONDAY_NOON.toEpochMilli(), received,
					"{\"ping_ms\":" + (10 + sample) + "}"));
			}
		}
		ActorFixtures.seedFirstTouches(client, projectId, KIND, "country", firstTouches);
		ActorFixtures.insertEvents(client, projectId, KIND, "player.heartbeat", heartbeats);
		ActorFixtures.insertEvent(client, projectId, KIND, "player.heartbeat", "nobody-recorded",
			MONDAY_NOON.toEpochMilli(), received, "{\"ping_ms\":50}");

		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);
		ActorSample answer = sample(projectId, "player.heartbeat", "ping_ms", "country").sample();

		assertThat(answer.truncated()).isTrue();
		assertThat(answer.groups()).hasSize(queryProperties.maxGroups() + 1);
		assertThat(answer.groups().getFirst().value()).isEqualTo("C" + (groupCount - 1));
		assertThat(answer.groups().getLast().value()).isNull();
	}

	@Test
	void sampleRejectsAPropertyThatIsNotDeclaredAsANumberOfTheEvent() {
		assertInvalid("player.join", "server", "country");
		assertInvalid("player.heartbeat", "ping_ms", "not_a_dimension");
	}

	/**
	 * Asserts that a sample over the given event, property and dimension is rejected as {@code invalid_query}.
	 */
	private void assertInvalid(String eventName, String property, String dimension) {
		assertThatThrownBy(() -> sample(projectId, eventName, property, dimension))
			.isInstanceOfSatisfying(ApiException.class,
				exception -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	/**
	 * @return the group with the given acquisition value, where null is the Unknown group
	 */
	private static ActorSampleGroup group(ActorSample answer, String value) {
		return answer.groups().stream()
			.filter(group -> Objects.equals(group.value(), value))
			.findFirst().orElseThrow();
	}

	private QueryResponse sample(UUID project, String eventName, String property, String dimension) {
		String json = "{\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\"" + WINDOW_FROM + "\",\"to\":\""
			+ WINDOW_TO + "\",\"sample\":{\"event_name\":\"" + eventName + "\",\"property\":\"" + property
			+ "\",\"acquisition_dimension\":\"" + dimension + "\"}}";
		QueryRequest request = mapper.readValue(json, QueryRequest.class);
		return samples.query(project, projects.findById(project).orElseThrow(), request);
	}


}
