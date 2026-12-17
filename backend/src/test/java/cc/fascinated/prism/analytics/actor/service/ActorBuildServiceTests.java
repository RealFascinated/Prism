package cc.fascinated.prism.analytics.actor.service;

import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.ActorBuildService.KindBuild;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests the scheduled build of actor kinds: which kinds a batch picks, how many it takes and that a kind with no data
 * still gets built. Rows use the real clock, so nothing here depends on a fixed date.
 */
class ActorBuildServiceTests extends IntegrationTestBase {

	private static final int ALL_KINDS = 1_000;
	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(), List.of());

	@Autowired
	private ActorBuildService buildService;

	@Autowired
	private ActorKindRepository actorKindRepository;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void aKindWithNoEventsIsBuiltByTheNextBatch() {
		UUID projectId = projectWithKind();

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).filteredOn((build) -> build.projectId().equals(projectId)).singleElement()
			.satisfies((build) -> assertThat(build.failed()).isFalse());
		assertThat(kind(projectId).getBuiltAt()).isNotNull();
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
	}

	@Test
	void aFencedKindIsNotBuilt() {
		UUID projectId = projectWithKind();
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = TRUE WHERE project_id = ?", projectId);

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).noneMatch((build) -> build.projectId().equals(projectId));
		assertThat(kind(projectId).getBuiltAt()).isNull();
		assertThat(kind(projectId).getPublishedRevision()).isZero();
	}

	@Test
	void aKindOfAProjectMarkedForDeletionIsNotBuilt() {
		UUID projectId = projectWithKind();
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = now() WHERE id = ?", projectId);

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).noneMatch((build) -> build.projectId().equals(projectId));
		assertThat(actorKindRepository.findBuildCandidates(PageRequest.of(0, ALL_KINDS)))
			.noneMatch((candidate) -> candidate.getProjectId().equals(projectId));
	}

	@Test
	void aBatchPublishesNoMoreKindsThanItsLimit() {
		projectWithKind();
		projectWithKind();
		projectWithKind();

		assertThat(buildService.runBatch(1)).hasSize(1);
	}

	/**
	 * Creates a project with one enabled actor kind and no events.
	 *
	 * @return the project
	 */
	private UUID projectWithKind() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		String rules = objectMapper.writeValueAsString(RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, rules));
		return projectId;
	}

	private ActorKindRow kind(UUID projectId) {
		return actorKindRepository.findOfProject(projectId, KIND).orElseThrow();
	}
}
