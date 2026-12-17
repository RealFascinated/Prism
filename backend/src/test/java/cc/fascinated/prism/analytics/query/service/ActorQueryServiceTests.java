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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class ActorQueryServiceTests extends IntegrationTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 30;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	private static final Instant ACTIVITY = Instant.parse("2026-12-05T12:00:00Z");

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

	private ActorQueryService queries;
	private UUID projectId;

	@BeforeEach
	void seedPublishedKind() {
		Clock clock = Clock.fixed(WATERMARK, ZoneOffset.UTC);
		queries = new ActorQueryService(actorKinds, snapshots, backfill, packs, runner, queryProperties, ingestProperties,
			clock, projects);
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
	@Disabled("bug: D01")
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
	@Disabled("bug: D04")
	void regressionLifecycleDaysBeforeRetainedHistoryStayNull() {
		QueryResponse response = query("""
			{"aggregation":"connected_ms","interval":"1d","from":"2026-12-01T00:00:00Z","to":"2026-12-03T00:00:00Z"}
			""");

		assertThat(response.coverage().gaps()).hasSize(1);
		assertThat(response.series().getFirst().values()).containsExactly(null, 0.0);
	}

	@Test
	@Disabled("bug: D05")
	void regressionNullMetricEntryIsAnInvalidQuery() {
		assertThatThrownBy(() -> query("""
			{"metrics":[null],"from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""")).isInstanceOfSatisfying(ApiException.class,
				(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	@Test
	@Disabled("bug: D05")
	void regressionNullFilterEntryIsAnInvalidQuery() {
		assertThatThrownBy(() -> query("""
			{"aggregation":"dau","interval":"1d","filters":[null],"from":"2026-12-05T00:00:00Z","to":"2026-12-06T00:00:00Z"}
			""")).isInstanceOfSatisfying(ApiException.class,
				(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	@Test
	@Disabled("bug: D09")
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
	@Disabled("bug: D10")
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
	@Disabled("bug: E03")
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

	private void insertEntrant(String actorId, String host) {
		insertActivity(actorId, "network.join", mapper.writeValueAsString(Map.of("join_host", host)));
		insertActivity(actorId, "player.join", "{}");
	}

	private void insertActivity(String actorId, String event, String properties) {
		long at = ACTIVITY.toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, KIND, event, actorId, at, at + 1_000, properties);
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
