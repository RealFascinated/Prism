package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.metadata.service.SegmentService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.TestActorEngine;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Wires the services the actor answer tests read through, so each test class only builds the answer service it covers.
 * Every answer test reads at the same watermark, so the clock and the coverage resolver are built from it here.
 */
abstract class ActorAnswerTestBase extends IntegrationTestBase {

	protected static final Instant WATERMARK = Instant.parse("2026-12-10T12:00:00Z");
	protected static final String KIND = "player";

	@Autowired
	protected ActorKindService actorKinds;

	@Autowired
	protected ActorSnapshotService snapshots;

	@Autowired
	protected PackRegistry packs;

	@Autowired
	protected QueryRunner runner;

	@Autowired
	protected QueryProperties queryProperties;

	@Autowired
	protected IngestProperties ingestProperties;

	@Autowired
	protected ProjectRepository projects;

	@Autowired
	protected ObjectMapper mapper;

	@Autowired
	protected Client client;

	@Autowired
	protected PresenceReader presenceReader;

	@Autowired
	protected ActorCountReader countReader;

	@Autowired
	protected SegmentService segments;

	@Autowired
	private ApplicationContext context;

	private TestActorEngine engine;

	/**
	 * Creates a Minecraft project whose {@code player} kind is enabled but not built yet.
	 *
	 * @param retentionDays the project's retention
	 * @param history       the earliest instant the kind's history is complete from
	 * @return the new project's id
	 */
	protected UUID seedKind(int retentionDays, Instant history) {
		return ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, retentionDays, history);
	}

	/**
	 * Builds the project's kinds from the events stored so far, as they stand at the watermark.
	 *
	 * @param project the project, which is built only the first time
	 */
	protected void publish(UUID project) {
		engine().publish(project);
	}

	protected TestActorEngine engine() {
		if (engine == null) {
			engine = new TestActorEngine(context, WATERMARK);
		}
		return engine;
	}

	protected Clock watermarkClock() {
		return Clock.fixed(WATERMARK, ZoneOffset.UTC);
	}

	protected ActorAnswerCoverageResolver coverage() {
		return new ActorAnswerCoverageResolver(snapshots, packs, (resolvedProject, resolvedServer) -> Optional.empty(),
			ingestProperties, queryProperties);
	}

	/**
	 * Asks the {@code actors} source, as a panel does.
	 *
	 * @param project the project to ask about
	 * @param kind its actor kind
	 * @param serverNames the names proxies route to the server of a {@code server_scope} under
	 * @param fields the request without its source and kind, as a JSON object
	 * @return the answer
	 */
	protected QueryResponse ask(UUID project, String kind, List<String> serverNames, String fields) {
		ActorQueryService queries = new ActorQueryService(actorKinds, coverage(), packs, runner, presenceReader,
			countReader, queryProperties, projects, (resolvedProject, resolvedServer) -> Optional.of(serverNames), segments);
		ObjectNode body = (ObjectNode) mapper.readTree(fields);
		body.put("source", "actors").put("actor_kind", kind);
		return queries.query(project, projects.findById(project).orElseThrow(), mapper.treeToValue(body, QueryRequest.class));
	}

	/**
	 * Names the columns of a table answer that has one row.
	 *
	 * @param answer the table
	 * @return the value of each metric
	 */
	protected static Map<String, Object> onlyRow(QueryResponse answer) {
		assertThat(answer.rows()).hasSize(1);
		return named(answer, answer.rows().getFirst());
	}

	protected static Map<String, Object> named(QueryResponse answer, List<Object> row) {
		Map<String, Object> cells = new LinkedHashMap<>();
		for (int column = 0; column < row.size(); column++) {
			cells.put(answer.columns().get(column).key(), row.get(column));
		}
		return cells;
	}

	/**
	 * Names the lines of a time series answer without groups.
	 *
	 * @param answer the time series
	 * @return the value of each day per metric
	 */
	protected static Map<String, List<Double>> lines(QueryResponse answer) {
		return answer.series().stream().collect(Collectors.toMap(QuerySeries::metric, QuerySeries::values));
	}
}
