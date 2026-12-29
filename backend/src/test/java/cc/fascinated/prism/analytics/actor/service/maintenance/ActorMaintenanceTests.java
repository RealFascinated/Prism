package cc.fascinated.prism.analytics.actor.service.maintenance;

import static cc.fascinated.prism.support.ActorFixtures.daysAgo;
import static cc.fascinated.prism.support.Problems.assertApiError;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.engine.KindHeads;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.ingest.commit.BatchKey;
import cc.fascinated.prism.analytics.ingest.commit.IngestBatch;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupWriter;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.TestActorEngine;
import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests the fence around actor data and the retention change that uses it. Rows are placed relative to the real clock,
 * never at fixed dates, and the retention values stay within the 1825-day limit, so nothing depends on when it runs.
 */
class ActorMaintenanceTests extends IntegrationTestBase {

	private static final String KIND = "player";

	@Autowired
	private ActorMaintenance actorMaintenance;

	@Autowired
	private ProjectCleanupService projectCleanupService;

	@Autowired
	private ActorKindRepository actorKindRepository;

	@Autowired
	private ActorKindService actorKindService;

	@Autowired
	private KindHeads heads;

	@Autowired
	private IngestGroupLog groupLog;

	@Autowired
	private IngestGroupWriter groupWriter;

	@Autowired
	private PackRegistry packs;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private Client client;

	@Test
	void aFenceBumpsTheEpochRejectsIngestAndIsNoOpWhenRepeated() {
		UUID projectId = projectWithKind(365);
		long epoch = kind(projectId).getEpoch();

		actorMaintenance.fence(projectId);
		assertThat(kind(projectId).isFenced()).isTrue();
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 1);
		assertApiError(() -> actorMaintenance.requireOpen(projectId), "project_maintenance");
		for (Set<String> batchKinds : List.of(Set.<String>of(), Set.of("other"))) {
			assertApiError(() -> actorKindService.resolveForIngest(projectId, batchKinds), "project_maintenance");
		}

		actorMaintenance.fence(projectId);
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 1);

		actorMaintenance.unfence(projectId);
		assertThat(kind(projectId).isFenced()).isFalse();
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 2);
		actorMaintenance.requireOpen(projectId);
		assertThat(actorKindService.resolveForIngest(projectId, Set.of())).isEmpty();
		assertThat(actorKindService.resolveForIngest(projectId, Set.of(KIND, "other"))).containsOnlyKeys(KIND);
	}

	@Test
	@Timeout(20)
	void regressionAFenceAfterTheDrainOfStoppedWritesDoesNotWait() {
		UUID projectId = projectWithKind(365);
		Binder binder = new Binder(new MapConfigurationPropertySource());
		ActorMaintenance productionDrain = new ActorMaintenance(actorKindRepository,
			binder.bindOrCreate("prism.actor-build", ActorBuildProperties.class),
			heads, groupLog, groupWriter, transactionManager, Clock.systemUTC());

		productionDrain.fence(projectId, Instant.now().minus(Duration.ofMinutes(2)));

		assertThat(kind(projectId).isFenced()).isTrue();
	}

	@Test
	void regressionEventsLeftInTheCommitLogDoNotReturnToAProjectWhoseDataWasRemoved() {
		UUID projectId = projectWithKind(365);
		IngestGroupLog.StoredGroup group = groupLog.open(List.of(IngestBatch.of(BatchKey.of(projectId, UUID.randomUUID()), 1,
			projectId, 365, Instant.now(), List.of(new ValidatedEvent("player.join", Instant.now(), null, KIND, "late",
				new LinkedHashMap<>())))));
		jdbcTemplate.update("UPDATE ingest_groups SET opened_at = now() - INTERVAL '2 minutes' WHERE id = ?", group.id());

		projectCleanupService.wipeProjectData(projectId);
		groupWriter.finishAll();

		assertThat(eventCount(projectId, "late")).isZero();
	}

	@ParameterizedTest
	@EnumSource
	void regressionAFailingEngineDoesNotKeepTheJobOfAFencedProjectRunning(TestActorEngine.Failing failing) {
		UUID other = projectWithKind(365);
		UUID removed = projectWithKind(365);
		TestActorEngine engine = new TestActorEngine(context, Instant.now());
		insertEvent(other, "player.join", "actor", daysAgo(1), 365);
		engine.publish(other);
		insertEvent(removed, "player.join", "actor", daysAgo(1), 365);
		engine.follow(removed);
		engine.tick();
		assertThat(heads.isJobRunning(removed)).isTrue();

		jdbcTemplate.update("UPDATE actor_kinds SET fenced = true, epoch = epoch + 1 WHERE project_id = ?", removed);
		long now = Instant.now().toEpochMilli();
		ActorFixtures.insertGroup(jdbcTemplate, client, other, KIND,
			List.of(new ActorFixtures.GroupEvent("player.join", "actor", now, now, "{}")));
		engine.fail(failing);
		assertThatThrownBy(engine::tick).hasMessage("simulated failure");

		assertThat(heads.isJobRunning(removed)).isFalse();
	}

	@Test
	void aRetentionDecreaseRemovesEventsOlderThanTheNewRetention() {
		UUID projectId = projectWithKind(365);
		insertEvent(projectId, "player.join", "old", daysAgo(10), 365);
		insertEvent(projectId, "player.join", "recent", daysAgo(1), 365);
		jdbcTemplate.update("UPDATE projects SET retention_days = 5 WHERE id = ?", projectId);

		projectCleanupService.applyRetention(projectId);

		assertThat(eventCount(projectId, "old")).isZero();
		assertThat(eventCount(projectId, "recent")).isEqualTo(1L);
		assertThat(kind(projectId).isFenced()).isFalse();
		projectCleanupService.applyRetention(projectId);

		assertThat(eventCount(projectId, "recent")).isEqualTo(1L);
		assertThat(kind(projectId).isFenced()).isFalse();
	}

	@Test
	void aRetentionChangeRebuildsOnlyTheChangedProject() {
		UUID changed = projectWithKind(365);
		UUID untouched = projectWithKind(365);
		TestActorEngine engine = new TestActorEngine(context, Instant.now());
		for (UUID projectId : List.of(changed, untouched)) {
			insertEvent(projectId, "player.join", "old", daysAgo(10), 365);
			insertEvent(projectId, "player.join", "recent", daysAgo(1), 365);
			engine.publish(projectId);
		}
		long untouchedBuild = buildOf(untouched);
		assertThat(sessionsOf(changed)).isEqualTo(2L);

		jdbcTemplate.update("UPDATE projects SET retention_days = 5 WHERE id = ?", changed);
		projectCleanupService.applyRetention(changed);
		engine.settleFrom(Instant.now().plusSeconds(60));

		assertThat(sessionsOf(changed)).isEqualTo(1L);
		assertThat(buildOf(untouched)).isEqualTo(untouchedBuild);
		assertThat(sessionsOf(untouched)).isEqualTo(2L);
	}

	private UUID projectWithKind(int retentionDays) {
		return ActorKindFixtures.seedKindProject(jdbcTemplate, objectMapper, packs, retentionDays, null);
	}

	private ActorKindRow kind(UUID projectId) {
		return actorKindRepository.findOfProject(projectId, KIND).orElseThrow();
	}

	private long eventCount(UUID projectId, String actorId) {
		return client.queryAll("SELECT count() AS row_count FROM events WHERE project_id = {projectId:UUID} "
			+ "AND actor_id = {actorId:String}", Map.of("projectId", projectId.toString(), "actorId", actorId))
			.getFirst().getLong("row_count");
	}

	private long buildOf(UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT build FROM actor_kinds WHERE project_id = ? AND kind = ?", Long.class,
			projectId, KIND);
	}

	private long sessionsOf(UUID projectId) {
		return client.queryAll("SELECT uniqExact(actor_id) AS actors FROM actor_history WHERE project_id = {projectId:UUID} "
			+ "AND generation = {build:UInt64} AND notEmpty(session_starts)", Map.of("projectId", projectId.toString(), "build",
			buildOf(projectId))).getFirst().getLong("actors");
	}

	private void insertEvent(UUID projectId, String eventName, String actorId, long timestampMillis, int retentionDays) {
		ActorFixtures.insertEvent(client, projectId, KIND, eventName, actorId, timestampMillis, timestampMillis,
			"{\"server\":\"s1\"}", retentionDays);
	}
}
