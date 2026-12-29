package cc.fascinated.prism.analytics.actor.engine;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.engine.KindHeads.Replacement;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

class KindHeadsTests extends IntegrationTestBase {

	private static final Duration LIFETIME = Duration.ofMinutes(1);

	@Autowired
	private KindHeads heads;

	@Autowired
	private PackRegistry packs;

	@Autowired
	private ObjectMapper mapper;

	private final UUID owner = UUID.randomUUID();
	private UUID project;

	@BeforeEach
	void takeTheLease() {
		jdbcTemplate.update("UPDATE actor_engine_lease SET expires_at = '-infinity'");
		assertThat(heads.holdLease(owner, LIFETIME)).isTrue();
		project = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, 30, null);
	}

	@Test
	void anEngineThatLostItsLeaseCommitsNothing() {
		KindHead head = head();
		UUID successor = UUID.randomUUID();
		assertThat(heads.holdLease(successor, LIFETIME)).isFalse();
		jdbcTemplate.update("UPDATE actor_engine_lease SET expires_at = '-infinity'");
		assertThat(heads.holdLease(successor, LIFETIME)).isTrue();

		assertThat(heads.replace(owner, List.of(new Replacement(head, next(head))))).containsExactly(false);
		assertThat(heads.activate(owner, new Replacement(head, next(head)), head.rulesRevision())).isFalse();
		assertThat(head()).isEqualTo(head);
		assertThat(heads.replace(successor, List.of(new Replacement(head, next(head))))).containsExactly(true);
	}

	@ParameterizedTest
	@ValueSource(strings = {"fenced = true", "epoch = epoch + 1", "published_revision = published_revision + 1",
		"build = build + 1", "generation = generation + 1"})
	void aKindThatChangedSinceItWasReadIsNotReplaced(String change) {
		KindHead read = head();
		jdbcTemplate.update("UPDATE actor_kinds SET " + change + " WHERE project_id = ?", project);
		KindHead changed = head();

		assertThat(heads.replace(owner, List.of(new Replacement(read, next(read))))).containsExactly(false);
		assertThat(heads.activate(owner, new Replacement(read, next(read)), read.rulesRevision())).isFalse();
		assertThat(head()).isEqualTo(changed);
	}

	@Test
	void aRebuildUnderRulesThatWereEditedAgainIsNotActivated() {
		KindHead read = head();
		jdbcTemplate.update("UPDATE actor_kinds SET pending_rules = rules, revision = revision + 1 WHERE project_id = ?",
			project);

		assertThat(heads.activate(owner, new Replacement(read, next(read)), read.rulesRevision())).isFalse();
		assertThat(heads.activate(owner, new Replacement(read, next(read)), read.rulesRevision() + 1)).isTrue();
		assertThat(head().editPending()).isFalse();
	}

	private static KindHead next(KindHead head) {
		return head.toBuilder().publishedRevision(head.publishedRevision() + 1).build(head.build() + 7).build();
	}

	private KindHead head() {
		return heads.load().stream().filter((kind) -> kind.projectId().equals(project)).findFirst().orElseThrow();
	}
}
