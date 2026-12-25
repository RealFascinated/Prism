package cc.fascinated.prism.analytics.actor.service;

import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.repository.ActorOpenActorRepository;
import cc.fascinated.prism.analytics.actor.service.ActorBuildService.KindBuild;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorReceiptScanner;
import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.maintenance.VersionCleanup;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests the scheduled build of actor kinds: which kinds a batch picks, how many it takes, that a kind with no data still
 * gets built, that a staged kind installs its bindings before it activates, and that a failed publication is retried
 * without leaving a visible revision behind.
 */
class ActorBuildServiceTests extends IntegrationTestBase {

	private static final int ALL_KINDS = 1_000;
	private static final String JOIN_EVENT = "player.join";
	private static final List<Stream> STREAMS = List.of(new Stream("backend", false, List.of("backend"), "player.join",
		"player.heartbeat", "player.quit", null, 60, new StreamKeys("server", null, 64, null, 300_000L, null)));
	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE, STREAMS, null, List.of(), List.of(), null);
	private static final ActorRules NONE_RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.NONE, null, null, List.of(), List.of(), null);
	private static final ActorRules RULES_WITH_ACQUISITION = new ActorRules(2, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE, STREAMS, null, List.of(),
		List.of(new Acquisition("join_host", ValueFormat.DNS, 253, null, null)), null);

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

	@MockitoSpyBean
	private Client client;

	@Autowired
	private SessionPublisher sessionPublisher;

	@Autowired
	private VersionCleanup versionCleanup;

	@Autowired
	private ActorReceiptScanner receiptScanner;

	@Autowired
	private ActorOpenActorRepository openActorRepository;

	@Autowired
	private SessionReader sessionReader;

	@Autowired
	private ActorBuildProperties buildProperties;

	@MockitoSpyBean
	private FirstTouchMaintenance firstTouchMaintenance;

	@MockitoSpyBean
	private ActorSnapshotService actorSnapshotService;

	@Test
	void aKindWithNoEventsIsBuiltByTheNextBatch() {
		UUID projectId = projectWithKind();

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).filteredOn((build) -> build.projectId().equals(projectId)).singleElement()
			.satisfies((build) -> assertThat(build.failed()).isFalse());
		assertThat(kind(projectId).getBuiltAt()).isNotNull();
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"UPDATE actor_kinds SET fenced = TRUE WHERE project_id = ?",
		"UPDATE projects SET deletion_requested_at = now() WHERE id = ?"})
	void ineligibleKindsAreNotBuilt(String ineligibleUpdate) {
		UUID projectId = projectWithKind();
		jdbcTemplate.update(ineligibleUpdate, projectId);

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).noneMatch((build) -> build.projectId().equals(projectId));
		assertThat(kind(projectId).getBuiltAt()).isNull();
		assertThat(kind(projectId).getPublishedRevision()).isZero();
	}

	/**
	 * A kind with a staged rules change gets its first-touch bindings installed by the batch, and only then is the staged
	 * revision published and the staged rules cleared.
	 */
	@Test
	void aStagedKindInstallsItsBindingsBeforeItPublishes() {
		UUID projectId = projectWithStagedFirstTouchKind();

		List<KindBuild> builds = buildService.runBatch(ALL_KINDS);

		assertThat(builds).filteredOn((build) -> build.projectId().equals(projectId)).singleElement()
			.satisfies((build) -> assertThat(build.failed()).isFalse());
		assertThat(kind(projectId).getPendingRules()).isNull();
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
		assertThat(bindingRows(projectId)).isPositive();
	}

	/**
	 * A fault after a publication has written its versions but before it advances the published revision leaves the
	 * previous revision visible, and the next run publishes cleanly.
	 */
	@Test
	void aFaultAfterTheWritesLeavesThePublishedRevisionAndRetriesCleanly() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "a-player", daysAgo(2));
		AtomicBoolean faulted = new AtomicBoolean();
		doAnswer((invocation) -> {
			ActorSnapshotService.Advance advance = invocation.getArgument(0);
			if (advance.projectId().equals(projectId) && faulted.compareAndSet(false, true)) {
				throw new IllegalStateException("injected publish fault");
			}
			return invocation.callRealMethod();
		}).when(actorSnapshotService).advancePublication(any());

		List<KindBuild> failedRun = buildService.runBatch(ALL_KINDS);

		assertThat(failedRun).filteredOn((build) -> build.projectId().equals(projectId)).singleElement()
			.satisfies((build) -> assertThat(build.failed()).isTrue());
		assertThat(kind(projectId).getPublishedRevision()).isZero();
		assertThat(sessionRows(projectId, 1L)).isPositive();

		List<KindBuild> retryRun = buildService.runBatch(ALL_KINDS);

		assertThat(retryRun).filteredOn((build) -> build.projectId().equals(projectId)).singleElement()
			.satisfies((build) -> assertThat(build.failed()).isFalse());
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
	}

	/**
	 * Two batches that run at the same time: exactly one publication wins, the other is skipped without failing, and the
	 * rows at the published revision have no duplicates.
	 */
	@Test
	void concurrentBatchesPublishARevisionOnlyOnce() throws Exception {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "a-player", daysAgo(2));
		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<List<KindBuild>>> runs = new ArrayList<>();
			for (int run = 0; run < 2; run++) {
				Callable<List<KindBuild>> batch = () -> {
					start.await();
					return buildService.runBatch(ALL_KINDS);
				};
				runs.add(executor.submit(batch));
			}
			start.countDown();

			long publications = 0;
			for (Future<List<KindBuild>> run : runs) {
				for (KindBuild build : run.get(2, TimeUnit.MINUTES)) {
					if (build.projectId().equals(projectId)) {
						assertThat(build.failed()).isFalse();
						if (build.outcome() == SessionPublisher.PublicationResult.Outcome.PUBLISHED) {
							publications++;
						}
					}
				}
			}

			assertThat(publications).isEqualTo(1L);
			assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
			assertThat(duplicateSessionRows(projectId, 1L)).isZero();
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void regressionBuildRetriesAnInstallThatFailedAfterFencing() {
		UUID projectId = projectWithStagedFirstTouchKind();
		AtomicBoolean faulted = new AtomicBoolean();
		doAnswer((invocation) -> {
			String query = invocation.getArgument(0, String.class);
			Map<?, ?> parameters = invocation.getArgument(1);
			if (query.startsWith("INSERT INTO actor_touch_bindings")
				&& projectId.toString().equals(parameters.get("projectId"))
				&& faulted.compareAndSet(false, true)) {
				assertThat(kind(projectId).isFenced()).isTrue();
				throw new IllegalStateException("injected first-touch failure after fencing");
			}
			return invocation.callRealMethod();
		}).when(client).execute(anyString(), anyMap());

		ActorBuildService build = buildAt(Instant.parse("2026-12-02T12:00:00Z"));
		assertThat(build.runBatch(ALL_KINDS)).filteredOn((result) -> result.projectId().equals(projectId))
			.singleElement().satisfies((result) -> assertThat(result.failed()).isTrue());
		assertThat(faulted).isTrue();
		assertThat(kind(projectId).getPendingRules()).isNotNull();

		assertThat(build.runBatch(ALL_KINDS)).filteredOn((result) -> result.projectId().equals(projectId))
			.singleElement().satisfies((result) -> assertThat(result.failed()).isFalse());
		assertThat(kind(projectId).isFenced()).isFalse();
		assertThat(kind(projectId).getPendingRules()).isNull();
	}

	@Test
	void idleBatchAdvancesCoverageWithoutANewRevision() {
		UUID projectId = projectWithKind();
		Instant firstAt = Instant.parse("2026-12-02T12:00:00Z");
		ActorBuildService build = buildAt(firstAt);
		assertThat(build.runBatch(ALL_KINDS)).filteredOn((result) -> result.projectId().equals(projectId))
			.singleElement().satisfies((result) -> assertThat(result.failed()).isFalse());
		long revision = kind(projectId).getPublishedRevision();
		Instant previousWatermark = kind(projectId).getReceiptUntil();

		Instant secondAt = firstAt.plusSeconds(30);
		assertThat(buildAt(secondAt).runBatch(ALL_KINDS))
			.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
			.satisfies((result) -> assertThat(result.outcome())
				.isEqualTo(SessionPublisher.PublicationResult.Outcome.NOTHING_TO_PUBLISH));
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(revision);
		assertThat(kind(projectId).getReceiptUntil()).isAfter(previousWatermark);
		assertThat(kind(projectId).getBuiltAt()).isEqualTo(secondAt);
	}

	@Test
	void anIdleKindWithoutSessionsKeepsAdvancingItsCoverageWithoutPublishing() {
		UUID projectId = projectWithKind(NONE_RULES);
		Instant firstAt = Instant.parse("2026-12-02T12:00:00Z");
		buildAt(firstAt).runBatch(ALL_KINDS);
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(1L);
		long revision = kind(projectId).getPublishedRevision();
		Instant previousWatermark = kind(projectId).getReceiptUntil();
		insertEvent(projectId, "a-player", firstAt.minusSeconds(60).toEpochMilli());

		Instant secondAt = firstAt.plusSeconds(30);
		assertThat(buildAt(secondAt).runBatch(ALL_KINDS))
			.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
			.satisfies((result) -> assertThat(result.outcome())
				.isEqualTo(SessionPublisher.PublicationResult.Outcome.NOTHING_TO_PUBLISH));
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(revision);
		assertThat(kind(projectId).getReceiptUntil()).isAfter(previousWatermark);
		assertThat(kind(projectId).getBuiltAt()).isEqualTo(secondAt);
	}

	@Test
	void switchingAKindFromNoSessionsToLifecycleReplaysItsWholeHistory() {
		UUID projectId = projectWithKind(NONE_RULES);
		Instant firstAt = Instant.parse("2026-12-02T12:00:00Z");
		insertEvent(projectId, "a-player", firstAt.minusSeconds(3_600).toEpochMilli());
		buildAt(firstAt).runBatch(ALL_KINDS);
		buildAt(firstAt.plusSeconds(30)).runBatch(ALL_KINDS);
		long revision = kind(projectId).getPublishedRevision();
		String lifecycle = objectMapper.writeValueAsString(RULES);
		long rulesRevision = kind(projectId).getRevision();
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> actorKindRepository
			.stagePendingRules(projectId, KIND, rulesRevision, lifecycle));

		assertThat(buildAt(firstAt.plusSeconds(60)).runBatch(ALL_KINDS))
			.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
			.satisfies((result) -> {
				assertThat(result.outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.PUBLISHED);
				assertThat(result.actorsReplayed()).isEqualTo(1);
				assertThat(result.rowsWritten()).isEqualTo(1L);
			});
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(revision + 1);
		assertThat(kind(projectId).getPendingRules()).isNull();
	}

	@Test
	void switchingALifecycleKindToNoneRemovesItsSessionsOnceReadersPass() {
		UUID projectId = projectWithKind();
		Instant firstAt = Instant.parse("2026-12-02T12:00:00Z");
		insertEvent(projectId, "a-player", firstAt.minusSeconds(100).toEpochMilli());
		buildAt(firstAt).runBatch(ALL_KINDS);
		long rulesRevision = kind(projectId).getRevision();
		String none = objectMapper.writeValueAsString(NONE_RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> actorKindRepository
			.stagePendingRules(projectId, KIND, rulesRevision, none));

		Instant switchAt = firstAt.plusSeconds(30);
		assertThat(buildAt(switchAt).runBatch(ALL_KINDS))
			.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
			.satisfies((result) -> assertThat(result.outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.PUBLISHED));
		assertThat(kind(projectId).getPendingRules()).isNull();
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM actor_open_actors WHERE project_id = ?",
			Integer.class, projectId)).isZero();
		assertThat(storedSessionRows(projectId)).isPositive();

		buildAt(switchAt.plus(buildProperties.readerLifetime()).plus(Duration.ofDays(1))).runBatch(ALL_KINDS);
		assertThat(storedSessionRows(projectId)).isZero();
	}

	@Test
	void anOpenActorIsTrackedAndKeepsPublishingAsItsSessionGrows() {
		UUID projectId = projectWithKind();
		Instant firstAt = Instant.parse("2026-12-02T12:00:00Z");
		insertEvent(projectId, "a-player", firstAt.minusSeconds(100).toEpochMilli());
		assertThat(buildAt(firstAt).runBatch(ALL_KINDS)).filteredOn((result) -> result.projectId().equals(projectId))
			.singleElement().satisfies((result) -> assertThat(result.failed()).isFalse());
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM actor_open_actors WHERE project_id = ? ",
			Integer.class, projectId)).isEqualTo(1);

		assertThat(buildAt(firstAt.plusSeconds(30)).runBatch(ALL_KINDS))
			.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
			.satisfies((result) -> {
				assertThat(result.outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.PUBLISHED);
				assertThat(result.rowsWritten()).isEqualTo(1L);
			});
		assertThat(kind(projectId).getPublishedRevision()).isEqualTo(2L);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM actor_open_actors WHERE project_id = ? ",
			Integer.class, projectId)).isEqualTo(1);
	}

	@Test
	void regressionBusyBuildCannotDeleteAnotherPublicationStagedRows() throws Exception {
		UUID projectId = projectWithKind();
		Instant publishAt = Instant.parse("2026-12-02T12:00:00Z");
		insertEvent(projectId, "a-player", publishAt.minusSeconds(60).toEpochMilli());
		CountDownLatch staged = new CountDownLatch(1);
		CountDownLatch finish = new CountDownLatch(1);
		doAnswer((invocation) -> {
			ActorSnapshotService.Advance advance = invocation.getArgument(0);
			if (advance.projectId().equals(projectId)) {
				staged.countDown();
				assertThat(finish.await(30, TimeUnit.SECONDS)).isTrue();
			}
			return invocation.callRealMethod();
		}).when(actorSnapshotService).advancePublication(any());

		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			Future<SessionPublisher.PublicationResult> winner =
				executor.submit(() -> sessionPublisher.publish(projectId, KIND, publishAt));
			try {
				assertThat(staged.await(30, TimeUnit.SECONDS)).isTrue();
				assertThat(sessionRows(projectId, 1)).isEqualTo(1);
				assertThat(buildAt(publishAt).runBatch(ALL_KINDS))
					.filteredOn((result) -> result.projectId().equals(projectId)).singleElement()
					.satisfies((result) -> assertThat(result.outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.BUSY));
			} finally {
				finish.countDown();
			}
			assertThat(winner.get(30, TimeUnit.SECONDS).outcome()).isEqualTo(SessionPublisher.PublicationResult.Outcome.PUBLISHED);
			assertThat(sessionRows(projectId, kind(projectId).getPublishedRevision())).isEqualTo(1);
		}
	}

	private ActorBuildService buildAt(Instant instant) {
		return new ActorBuildService(actorKindRepository, openActorRepository, sessionPublisher, firstTouchMaintenance,
			versionCleanup, receiptScanner, sessionReader, Clock.fixed(instant, ZoneOffset.UTC), transactionManager);
	}

	/**
	 * Creates a generic project with one enabled actor kind and no events.
	 *
	 * @return the project
	 */
	private UUID projectWithKind() {
		return projectWithKind(RULES);
	}

	private UUID projectWithKind(ActorRules rules) {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		enableKind(projectId, rules);
		return projectId;
	}

	/**
	 * Creates a Minecraft project whose kind has its first-touch rules staged, so the next build must install bindings.
	 *
	 * @return the project
	 */
	private UUID projectWithStagedFirstTouchKind() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", projectId);
		enableKind(projectId, RULES);
		long revision = kind(projectId).getRevision();
		String staged = objectMapper.writeValueAsString(RULES_WITH_ACQUISITION);
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> {
			if (actorKindRepository.stagePendingRules(projectId, KIND, revision, staged) != 1) {
				throw new IllegalStateException("Test kind was not staged");
			}
		});
		return projectId;
	}

	/**
	 * Enables the test kind of a project with the given rules and no events.
	 *
	 * @param projectId the project
	 * @param rules the rules to enable the kind with
	 */
	private void enableKind(UUID projectId, ActorRules rules) {
		String json = objectMapper.writeValueAsString(rules);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, json));
	}

	private ActorKindRow kind(UUID projectId) {
		return actorKindRepository.findOfProject(projectId, KIND).orElseThrow();
	}

	private static long daysAgo(int days) {
		return Instant.now().minus(days, ChronoUnit.DAYS).toEpochMilli();
	}

	/**
	 * Inserts one join event of the test kind for a single actor, under the project's 365 day retention.
	 *
	 * @param projectId the project
	 * @param actorId the actor
	 * @param timestampMillis the event time
	 */
	private void insertEvent(UUID projectId, String actorId, long timestampMillis) {
		String timestamp = ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestampMillis));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + KIND + "', '" + JOIN_EVENT + "', '"
			+ actorId + "', '" + timestamp + "', '" + timestamp + "', 365, '{\"server\":\"s1\"}')").join();
	}

	private long bindingRows(UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_touch_bindings "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString())).getFirst()
			.getLong("row_count");
	}

	/**
	 * Counts the session versions at one revision that repeat another version of the same session.
	 *
	 * @param projectId the project
	 * @param revision the publication revision
	 * @return how many versions are duplicates of another at the revision
	 */
	private long duplicateSessionRows(UUID projectId, long revision) {
		return client.queryAll("SELECT count() - uniqExact(actor_id, scope, partition_key, started_at) AS duplicate_count "
			+ "FROM actor_sessions WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND publish_revision = {revision:UInt64}",
			Map.of("projectId", projectId.toString(), "actorKind", KIND, "revision", revision)).getFirst()
			.getLong("duplicate_count");
	}

	/**
	 * Counts the session versions a publication wrote at one revision, whether or not they are visible yet.
	 *
	 * @param projectId the project
	 * @param revision the publication revision
	 * @return the number of versions written at the revision
	 */
	private long sessionRows(UUID projectId, long revision) {
		return client.queryAll("SELECT count() AS row_count FROM actor_sessions WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String} AND publish_revision = {revision:UInt64}",
			Map.of("projectId", projectId.toString(), "actorKind", KIND, "revision", revision)).getFirst()
			.getLong("row_count");
	}

	/**
	 * Counts every stored session version of the test kind, at any revision and tombstones included.
	 *
	 * @param projectId the project
	 * @return the number of stored versions
	 */
	private long storedSessionRows(UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_sessions WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String}", Map.of("projectId", projectId.toString(), "actorKind", KIND))
			.getFirst().getLong("row_count");
	}
}
