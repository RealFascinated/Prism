package cc.fascinated.prism.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.metadata.service.SegmentService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ActorQueryServiceTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 30;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final Instant ACTIVITY = Instant.parse("2026-12-05T12:00:00Z");
	private static final String WINDOW = "\"from\":\"2026-12-05T00:00:00Z\",\"to\":\"2026-12-06T00:00:00Z\"";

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
	private SegmentService segments;

	private ActorQueryService queries;
	private UUID projectId;

	@BeforeEach
	void seedPublishedKind() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		queries = new ActorQueryService(actorKinds, snapshots, backfill, packs, runner, queryProperties, ingestProperties,
			clock, projects, (resolvedProject, resolvedServer) -> Optional.empty(), segments);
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
	void regressionFencedKindWithCompletedBackfillWithholdsActorCounts() {
		insertActivity("actor-one", "player.join", "{}");
		String request = """
			{"aggregation":"dau","interval":"1d","from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""";
		assertThat(query(request).series().getFirst().values()).containsExactly(1.0);
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = TRUE WHERE project_id = ? AND kind = ?", projectId, KIND);

		QueryResponse fenced = query(request);

		assertThat(fenced.series().getFirst().values()).containsExactly((Double) null);
	}

	@Test
	void regressionLifecycleDaysBeforeRetainedHistoryStayNull() {
		QueryResponse response = query("""
			{"aggregation":"connected_ms","interval":"1d","from":"2026-12-01T00:00:00Z","to":"2026-12-03T00:00:00Z"}
			""");

		assertThat(response.coverage().gaps()).hasSize(1);
		assertThat(response.series().getFirst().values()).containsExactly(null, 0.0);
	}

	@ParameterizedTest
	@MethodSource("queriesWithNullEntries")
	void regressionNullEntriesAreInvalidQueries(String queryJson) {
		assertThatThrownBy(() -> query(queryJson)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	static List<String> queriesWithNullEntries() {
		return List.of("""
			{"metrics":[null],"from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""", """
			{"aggregation":"dau","interval":"1d","filters":[null],"from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""");
	}

	@Test
	void regressionAcquisitionValueAllHasADistinctSeriesIdentity() {
		insertEntrant("actor-one", "all");
		insertEntrant("actor-two", "second.example");
		firstTouchMaintenance.install(projectId);

		QueryResponse response = groupedCohorts();

		assertThat(response.series()).extracting(QuerySeries::values)
			.containsExactlyInAnyOrder(List.of(2.0), List.of(1.0), List.of(1.0));
		assertThat(response.series()).extracting(QuerySeries::group).doesNotHaveDuplicates();
	}

	@Test
	void regressionFutureCohortWindowKeepsItsColumnsWithoutReportingABuild() {
		QueryResponse response = query("""
			{"aggregation":"cohort_size","horizon_days":[1],"acquisition_dimension":"join_host",
			"from":"2026-12-11T00:00:00Z","to":"2026-12-12T00:00:00Z"}
			""");

		assertSoftly((assertions) -> {
			assertions.assertThat(response.coverage().status()).isNotEqualTo("building");
			assertions.assertThat(response.columns()).extracting(QueryColumn::key)
				.containsExactly("join_host", "horizon", "cohort_size");
		});
	}

	@Test
	void regressionOrdinarySessionPublicationKeepsTheRulesRevisionFirstTouch() {
		insertEntrant("actor-one", "first.example");
		firstTouchMaintenance.install(projectId);
		assertThat(groupedCohorts().series()).anyMatch(ActorQueryServiceTests::hasFirstTouchGroup);

		SessionPublisher.PublicationResult publication = publisher.publish(projectId, KIND, WATERMARK.plusSeconds(900));

		assertThat(publication.outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.PUBLISHED);
		assertThat(publication.publishedRevision()).isEqualTo(2);
		assertThat(groupedCohorts().series()).anyMatch(ActorQueryServiceTests::hasFirstTouchGroup);
	}

	private static boolean hasFirstTouchGroup(QuerySeries series) {
		return "first.example".equals(series.group().get("join_host"));
	}

	@ParameterizedTest
	@MethodSource("segmentsAndDailyActors")
	void segmentFiltersTheDailyActorsItSelects(String predicateJson, double expectedActors) {
		insertEntrant("actor-a", "first.example");
		insertAt(projectId, "actor-a", "player.death", ACTIVITY, "{\"kind\":\"fast\"}");
		insertAt(projectId, "actor-b", "player.join", ACTIVITY, "{}");
		insertAt(projectId, "actor-c", "player.join", ACTIVITY, "{}");
		insertAt(projectId, "actor-c", "player.death", ACTIVITY, "{\"kind\":\"slow\"}");
		insertAt(projectId, "actor-c", "player.death", ACTIVITY.plusSeconds(1), "{\"kind\":\"slow\"}");
		insertAt(projectId, "actor-d", "player.join", ACTIVITY, "{}");
		insertAt(projectId, "actor-d", "player.death", Instant.parse("2026-12-04T12:00:00Z"), "{\"kind\":\"slow\"}");
		UUID segmentId = saveSegment(projectId, predicateJson);

		QueryResponse response = query("{\"aggregation\":\"dau\",\"interval\":\"1d\",\"segment\":\"" + segmentId + "\","
			+ WINDOW + "}");

		assertThat(response.series().getFirst().values()).containsExactly(expectedActors);
	}

	static List<Arguments> segmentsAndDailyActors() {
		String deathOnDay = "\"event_name\":\"player.death\",\"from\":\"2026-12-05\",\"to\":\"2026-12-05\"";
		String slowOnDay = "\"event_name\":\"player.death\",\"property\":\"kind\",\"value\":\"slow\"";
		return List.of(
			Arguments.of("{\"type\":\"event_count\"," + deathOnDay + ",\"min\":1}", 2.0),
			Arguments.of("{\"type\":\"event_count\"," + deathOnDay + ",\"min\":2}", 1.0),
			Arguments.of("{\"type\":\"event_count\"," + deathOnDay + ",\"min\":1,\"max\":1}", 1.0),
			Arguments.of("{\"type\":\"first_occurrence\"," + deathOnDay + "}", 2.0),
			Arguments.of("{\"type\":\"first_occurrence\",\"event_name\":\"player.death\","
				+ "\"from\":\"2026-12-04\",\"to\":\"2026-12-04\"}", 1.0),
			Arguments.of("{\"type\":\"property_equals\"," + slowOnDay + ",\"from\":\"2026-12-04\",\"to\":\"2026-12-05\"}", 2.0),
			Arguments.of("{\"type\":\"not\",\"node\":{\"type\":\"event_count\"," + deathOnDay + ",\"min\":1}}", 2.0),
			Arguments.of("{\"type\":\"all\",\"nodes\":[{\"type\":\"event_count\"," + deathOnDay + ",\"min\":1},"
				+ "{\"type\":\"not\",\"node\":{\"type\":\"property_equals\"," + slowOnDay
				+ ",\"from\":\"2026-12-05\",\"to\":\"2026-12-05\"}}]}", 1.0),
			Arguments.of("{\"type\":\"any\",\"nodes\":[{\"type\":\"first_occurrence\",\"event_name\":\"player.death\","
				+ "\"from\":\"2026-12-04\",\"to\":\"2026-12-04\"},{\"type\":\"property_equals\"," + slowOnDay
				+ ",\"from\":\"2026-12-05\",\"to\":\"2026-12-05\"}]}", 2.0));
	}

	@Test
	void segmentOfAnotherProjectIsAnInvalidQuery() {
		UUID otherProjectId = ProjectFixtures.seedProject(jdbcTemplate, RETENTION_DAYS, false);
		UUID foreignSegmentId = saveSegment(otherProjectId, "{\"type\":\"all\",\"nodes\":[{\"type\":\"event_count\","
			+ "\"event_name\":\"player.join\",\"min\":1,\"from\":\"2026-12-05\",\"to\":\"2026-12-05\"}]}");
		String request = "{\"aggregation\":\"dau\",\"interval\":\"1d\",\"segment\":\"" + foreignSegmentId + "\"," + WINDOW + "}";

		assertThatThrownBy(() -> query(request)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	@Test
	void segmentIsRejectedOnDashboards() {
		UUID segmentId = saveSegment(projectId, "{\"type\":\"all\",\"nodes\":[{\"type\":\"event_count\","
			+ "\"event_name\":\"player.join\",\"min\":1,\"from\":\"2026-12-05\",\"to\":\"2026-12-05\"}]}");
		ObjectNode body = (ObjectNode) mapper.readTree("{\"aggregation\":\"dau\",\"interval\":\"1d\",\"segment\":\""
			+ segmentId + "\"," + WINDOW + "}");
		body.put("source", "actors").put("actor_kind", KIND).put("stream", "backend");
		QueryRequest request = mapper.treeToValue(body, QueryRequest.class);

		assertThatThrownBy(() -> queries.checkDefinition(projectId, request)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	private void insertEntrant(String actorId, String host) {
		insertActivity(actorId, "network.join", mapper.writeValueAsString(Map.of("join_host", host)));
		insertActivity(actorId, "player.join", "{}");
	}

	private void insertActivity(String actorId, String event, String properties) {
		insertAt(projectId, actorId, event, ACTIVITY, properties);
	}

	private void insertAt(UUID owningProjectId, String actorId, String event, Instant at, String properties) {
		long millis = at.toEpochMilli();
		ActorFixtures.insertEvent(client, owningProjectId, KIND, event, actorId, millis, millis + 1_000, properties);
	}

	private UUID saveSegment(UUID owningProjectId, String predicateJson) {
		return jdbcTemplate.queryForObject("""
			INSERT INTO saved_segments (project_id, name, kind, predicate, updated_at)
			VALUES (?, ?, 'actors', CAST(? AS jsonb), ?) RETURNING id
			""", UUID.class, owningProjectId, "segment-" + UUID.randomUUID(), predicateJson, Timestamp.from(WATERMARK));
	}

	private QueryResponse groupedCohorts() {
		return query("""
			{"aggregation":"cohort_size","horizon_days":[1],"acquisition_dimension":"join_host","interval":"1d",
			"from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""");
	}

	private QueryResponse query(String fields) {
		ObjectNode body = (ObjectNode) mapper.readTree(fields);
		body.put("source", "actors").put("actor_kind", KIND).put("stream", "backend");
		QueryRequest request = mapper.treeToValue(body, QueryRequest.class);
		return queries.query(projectId, projects.findById(projectId).orElseThrow(), request);
	}
}
