package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPresenceCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPresencePlan;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorPresence;
import cc.fascinated.prism.analytics.query.compiler.actor.PresenceMeasure;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryWindows;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ActorPresenceTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 30;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final Instant ACTIVITY = Instant.parse("2026-12-05T12:00:00Z");
	private static final String DAY_START = "2026-12-05T00:00:00Z";
	private static final String DAY_END = "2026-12-06T00:00:00Z";
	private static final String NEXT_DAY_END = "2026-12-07T00:00:00Z";

	@Autowired
	private ActorKindService actorKinds;

	@Autowired
	private ActorSnapshotService snapshots;

	@Autowired
	private ActorDayBackfillService backfill;

	@Autowired
	private ActorActivityNames activityNames;

	@Autowired
	private FirstTouchMaintenance firstTouchMaintenance;

	@Autowired
	private SessionPublisher publisher;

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

	@Autowired
	private QueryWindows queryWindows;

	private ActorPresenceService presence;
	private UUID projectId;

	@BeforeEach
	void seedPublishedKind() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		presence = new ActorPresenceService(actorKinds, snapshots, backfill, packs, runner, queryProperties,
			ingestProperties, clock, queryWindows);
		projectId = ProjectFixtures.seedProject(jdbcTemplate, RETENTION_DAYS, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", projectId);
		ActorRules rules = packs.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("""
			INSERT INTO actor_kinds (project_id, kind, rules, published_revision, history_from, receipt_until, built_at)
			VALUES (?, ?, CAST(? AS jsonb), 1, ?, ?, ?)
			""", projectId, KIND, mapper.writeValueAsString(rules), Timestamp.from(HISTORY), Timestamp.from(WATERMARK),
			Timestamp.from(WATERMARK));
		activityNames.publish(projectId, KIND, 1, rules);
		LocalDate today = LocalDate.ofInstant(WATERMARK, ZoneOffset.UTC);
		backfill.backfillUnit(projectId, KIND, YearMonth.from(today.minusDays(RETENTION_DAYS)), today);
		backfill.backfillUnit(projectId, KIND, YearMonth.from(today), today);
	}

	@Test
	void retainedReachCountsDistinctActorsActiveInTheRange() {
		insertActivity("actor-one", "player.join", "{}");
		insertActivity("actor-two", "player.join", "{}");

		PresenceResult result = presence("retained_reach", DAY_START, DAY_END, "", "");

		assertThat(result.status()).isEqualTo("ok");
		assertThat(result.retainedReach()).isEqualTo(2L);
		assertThat(result.firstObservedCount()).isNull();
	}

	@Test
	void firstObservedCountOnlyCountsActorsFirstSeenInTheRange() {
		insertActivity("actor-one", "player.join", "{}");
		insertActivity("actor-two", "player.join", "{}");

		PresenceResult inRange = presence("first_observed_count", DAY_START, DAY_END, "", "");
		PresenceResult afterRange = presence("first_observed_count", DAY_END, NEXT_DAY_END, "", "");

		assertThat(inRange.firstObservedCount()).isEqualTo(2L);
		assertThat(afterRange.firstObservedCount()).isZero();
	}

	@Test
	void presenceSeriesIsZeroForCoveredBucketsWithoutSessionsAndNullOutsideHistory() {
		PresenceResult result = presence("presence_series", "2026-12-01T22:00:00Z", DAY_END, "\"interval\":\"1h\",", "");

		assertThat(result.timestamps()).hasSize(98);
		assertThat(result.series()).hasSize(1);
		PresenceResult.Series network = result.series().getFirst();
		assertThat(network.group()).isNull();
		assertThat(network.peak()).isZero();
		assertThat(network.peakTime()).isNull();
		assertThat(network.pcu().subList(0, 2)).containsExactly(null, null);
		assertThat(network.pcu().subList(2, 98)).allMatch((value) -> value == 0L);
		assertThat(network.peakAt().get(5)).isNull();
		assertThat(result.quality()).isEqualTo("partial");
	}

	@Test
	void acquisitionBreakdownGroupsActorsByTheirFirstTouchValue() {
		insertEntrant("actor-one", "first.example");
		insertEntrant("actor-two", "second.example");
		firstTouchMaintenance.install(projectId);

		PresenceResult result = presence("acquisition_breakdown", DAY_START, DAY_END,
			"\"acquisition_dimension\":\"join_host\",", ",\"membership\":\"window\"");

		PresenceResult.Acquisition acquisition = result.acquisition();
		assertThat(acquisition.total()).isEqualTo(2L);
		assertThat(acquisition.incomplete()).isZero();
		assertThat(acquisition.groups()).extracting(PresenceResult.Group::label)
			.containsExactlyInAnyOrder("first.example", "second.example");
		assertThat(acquisition.remainder()).isZero();
	}

	@Test
	void groupByServerIsOnlyAcceptedForPresenceSeries() {
		assertThatThrownBy(() -> presence("retained_reach", DAY_START, DAY_END, "", ",\"group_by\":\"server\""))
			.isInstanceOf(ApiException.class)
			.hasMessageContaining("group_by applies to presence_series only");
	}

	@Test
	void unknownMeasureIsRejected() {
		assertThatThrownBy(() -> presence("unique_everything", DAY_START, DAY_END, "", ""))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void asOfBeforeCoveredHistoryIsRejected() {
		assertThatThrownBy(() -> presence("retained_reach", DAY_START, DAY_END, "",
			",\"as_of\":\"2026-11-01T00:00:00Z\""))
			.isInstanceOf(ApiException.class)
			.hasMessageContaining("as_of");
	}

	@Test
	void changedSnapshotRevisionIsConflict() {
		assertThatThrownBy(() -> presence("retained_reach", DAY_START, DAY_END, "", ",\"snapshot_revision\":99"))
			.isInstanceOf(ApiException.class)
			.satisfies((exception) -> assertThat(((ApiException) exception).getCode())
				.isEqualTo("presence_snapshot_moved"));
	}

	@Test
	void answerExactlyAtTheStaleThresholdIsFresh() {
		PresenceResult atThreshold = presence("retained_reach", DAY_START, DAY_END, "",
			",\"as_of\":\"" + WATERMARK.minusSeconds(150) + "\"");
		PresenceResult pastThreshold = presence("retained_reach", DAY_START, DAY_END, "",
			",\"as_of\":\"" + WATERMARK.minusSeconds(151) + "\"");

		assertThat(atThreshold.stale()).isFalse();
		assertThat(atThreshold.quality()).isEqualTo("fresh");
		assertThat(pastThreshold.stale()).isTrue();
		assertThat(pastThreshold.quality()).isEqualTo("stale");
	}

	@Test
	void scanLongerThanTheBudgetAnswersOverBudgetWithoutMeasures() {
		QueryProperties tightBudget = new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100,
			1_000_000L, Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700, Duration.ofDays(1));
		ActorPresencePlan plan = new ActorPresencePlan(projectId, KIND, PresenceMeasure.RETAINED_REACH, List.of("player.join"),
			List.of(), "server", null, false, Instant.parse(DAY_START), Instant.parse(DAY_END),
			Instant.parse(DAY_START).toEpochMilli(), 0L, 0, null, false, 10, RETENTION_DAYS);
		ActorCoverage coverage = new ActorCoverage(WATERMARK, LocalDate.ofInstant(HISTORY, ZoneOffset.UTC), true,
			ingestProperties.maxTimestampAge(), 1L, 1L);

		CompiledActorPresence compiled = ActorPresenceCompiler.compile(plan, coverage, WATERMARK, tightBudget);

		assertThat(compiled.status()).isEqualTo(CompiledActorPresence.OVER_BUDGET);
		assertThat(compiled.scan()).isNotNull();
	}

	/**
	 * Runs a presence query and returns its presence answer.
	 *
	 * @param topLevelFields request fields outside the presence block, each followed by a comma, or empty
	 * @param presenceFields extra presence fields, each preceded by a comma, or empty
	 */
	private PresenceResult presence(String measure, String from, String to, String topLevelFields,
		String presenceFields) {
		return presenceResponse(measure, from, to, topLevelFields, presenceFields).presence();
	}

	private QueryResponse presenceResponse(String measure, String from, String to, String topLevelFields,
		String presenceFields) {
		String json = "{" + topLevelFields + "\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\""
			+ from + "\",\"to\":\"" + to + "\",\"presence\":{\"measure\":\"" + measure + "\"" + presenceFields + "}}";
		ObjectNode body = (ObjectNode) mapper.readTree(json);
		QueryRequest request = mapper.treeToValue(body, QueryRequest.class);
		return presence.query(projectId, projects.findById(projectId).orElseThrow(), request);
	}

	private void insertEntrant(String actorId, String host) {
		insertActivity(actorId, "network.join", mapper.writeValueAsString(Map.of("join_host", host)));
		insertActivity(actorId, "player.join", "{}");
	}

	private void insertActivity(String actorId, String event, String properties) {
		long at = ACTIVITY.toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, KIND, event, actorId, at, at + 1_000, properties);
	}
}
