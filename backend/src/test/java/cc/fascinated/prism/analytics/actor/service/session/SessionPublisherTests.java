package cc.fascinated.prism.analytics.actor.service.session;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.VersionCleanup;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher.PublicationResult;
import cc.fascinated.prism.analytics.actor.service.session.SessionPublisher.PublicationResult.Outcome;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class SessionPublisherTests extends IntegrationTestBase {

	private static final long SECOND = 1000L;
	private static final long HOUR = 3_600 * SECOND;
	private static final long DAY = 24 * HOUR;
	/** The build time of the first publication; its watermark is 35 seconds earlier. */
	private static final long FIRST_PUBLISH_AT = BASE + 3_600 * SECOND;
	private static final long SECOND_PUBLISH_AT = BASE + 7_200 * SECOND;
	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(), List.of());

	@Autowired
	private SessionPublisher publisher;

	@Autowired
	private VersionCleanup versionCleanup;

	@Autowired
	private SessionReader reader;

	@Autowired
	private ActorBuildProperties properties;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ActorKindRepository actorKindRepository;

	@Autowired
	private ActorSnapshotService actorSnapshotService;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private Client client;

	@Test
	void aLateEventWritesOnlyTheChangedSessionAtTheNewRevision() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "x1", BASE + 100 * SECOND, BASE + 100 * SECOND);
		insertEvent(projectId, "player.quit", "x1", BASE + 200 * SECOND, BASE + 200 * SECOND);
		insertEvent(projectId, "player.join", "x2", BASE + 300 * SECOND, BASE + 300 * SECOND);
		insertEvent(projectId, "player.quit", "x2", BASE + 400 * SECOND, BASE + 400 * SECOND);
		PublicationResult first = publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT));
		assertThat(first.outcome()).isEqualTo(Outcome.PUBLISHED);
		assertThat(first.publishedRevision()).isEqualTo(1L);
		assertThat(first.rowsWritten()).isEqualTo(2L);

		insertEvent(projectId, "player.join", "x1", BASE + 1_000 * SECOND, FIRST_PUBLISH_AT);
		insertEvent(projectId, "player.quit", "x1", BASE + 1_100 * SECOND, FIRST_PUBLISH_AT);
		PublicationResult second = publisher.publish(projectId, KIND, Instant.ofEpochMilli(SECOND_PUBLISH_AT));

		assertThat(second.outcome()).isEqualTo(Outcome.PUBLISHED);
		assertThat(second.publishedRevision()).isEqualTo(2L);
		assertThat(second.rowsWritten()).isEqualTo(1L);
		assertThat(rowCount(projectId, "x1", 2L)).isEqualTo(1L);
		assertThat(rowCount(projectId, "x2", 2L)).isZero();
	}

	@Test
	void aPublicationThatDoesNotMoveTheWatermarkPublishesNothing() {
		UUID projectId = projectWithKind();
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);

		PublicationResult repeated = publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT));

		assertThat(repeated.outcome()).isEqualTo(Outcome.NOTHING_TO_PUBLISH);
		assertThat(repeated.publishedRevision()).isEqualTo(1L);
	}

	@Test
	void aDeletedProjectWritesNothing() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "gone", BASE + 100 * SECOND, BASE + 100 * SECOND);
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = now() WHERE id = ?", projectId);

		PublicationResult result = publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT));

		assertThat(result.outcome()).isEqualTo(Outcome.PROJECT_UNAVAILABLE);
		assertThat(rowCount(projectId, "gone", 1L)).isZero();
	}

	@Test
	void aFencedKindWritesNothing() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "held", BASE + 100 * SECOND, BASE + 100 * SECOND);
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = TRUE WHERE project_id = ?", projectId);

		PublicationResult result = publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT));

		assertThat(result.outcome()).isEqualTo(Outcome.FENCED);
		assertThat(rowCount(projectId, "held", 1L)).isZero();
	}

	@Test
	void aStaleGuardLosesAndLeavesThePublishedRevisionAlone() {
		UUID projectId = projectWithKind();
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);
		long epoch = actorKindRepository.findOfProject(projectId, KIND).orElseThrow().getEpoch();

		boolean advanced = actorSnapshotService.advancePublication(new ActorSnapshotService.Advance(projectId, KIND,
			epoch, 1L, 0L, null, 2L, Instant.ofEpochMilli(SECOND_PUBLISH_AT), Instant.ofEpochMilli(SECOND_PUBLISH_AT),
			Instant.ofEpochMilli(BASE)));

		assertThat(advanced).isFalse();
		assertThat(actorKindRepository.findOfProject(projectId, KIND).orElseThrow().getPublishedRevision())
			.isEqualTo(1L);
	}

	@Test
	void oversizedHorizonIsSplitIntoSeveralPublications() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "long", BASE + 100 * SECOND, BASE + 100 * SECOND);
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);
		Instant firstHorizon = receiptUntil(projectId);

		PublicationResult second = publisher.publish(projectId, KIND,
			Instant.ofEpochMilli(FIRST_PUBLISH_AT + 10 * HOUR));

		assertThat(second.outcome()).isEqualTo(Outcome.PUBLISHED);
		assertThat(receiptUntil(projectId)).isEqualTo(firstHorizon.plus(properties.maxHorizonSpan()));
	}

	@Test
	void aCrashAfterStagedWritesLeavesThemInvisibleUntilCleanupRemovesThem() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "crashed", BASE + 100 * SECOND, BASE + 100 * SECOND);
		insertEvent(projectId, "player.quit", "crashed", BASE + 200 * SECOND, BASE + 200 * SECOND);
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);
		SessionFixtures.insertStoredSessions(client, List.of(new SessionRow(projectId, KIND, "crashed", "", Scope.ACTOR, "",
			2L, false, BASE + 100 * SECOND, BASE + 150 * SECOND, BASE + 150 * SECOND,
			List.of(new Range(BASE + 100 * SECOND, BASE + 150 * SECOND)), List.of(), 0L, CloseReason.QUIT, false, false,
			false, Map.of(), 365)));

		assertThat(rowCount(projectId, "crashed", 2L)).isEqualTo(1L);
		assertThat(visible(projectId, 1L)).singleElement()
			.satisfies((row) -> assertThat(row.endAt()).isEqualTo(BASE + 200 * SECOND));

		versionCleanup.cleanup(projectId, KIND, () -> 1L, Instant.ofEpochMilli(FIRST_PUBLISH_AT));
		assertThat(rowCount(projectId, "crashed", 2L)).isZero();
		assertThat(rowCount(projectId, "crashed", 1L)).isEqualTo(1L);
	}

	@Test
	void aReaderPinnedToAnOlderRevisionNeverSeesARowOfANewerOne() {
		UUID projectId = projectWithKind();
		insertEvent(projectId, "player.join", "pinned", BASE + 100 * SECOND, BASE + 100 * SECOND);
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(FIRST_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);
		insertEvent(projectId, "player.quit", "pinned", BASE + 1_100 * SECOND, FIRST_PUBLISH_AT);
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(SECOND_PUBLISH_AT)).outcome())
			.isEqualTo(Outcome.PUBLISHED);

		List<SessionRow> atOne = visible(projectId, 1L);
		assertThat(atOne).hasSize(1);
		assertThat(atOne.getFirst().publishRevision()).isEqualTo(1L);
		assertThat(atOne.getFirst().endAt()).isNotEqualTo(BASE + 1_100 * SECOND);

		List<SessionRow> atTwo = visible(projectId, 2L);
		assertThat(atTwo).hasSize(1);
		assertThat(atTwo.getFirst().publishRevision()).isEqualTo(2L);
		assertThat(atTwo.getFirst().endAt()).isEqualTo(BASE + 1_100 * SECOND);
	}

	@Test
	void aLateQuitAcrossMidnightRewritesTheOpenSessionAndItsStartDay() {
		UUID projectId = projectWithKind();
		long midnight = Math.ceilDiv(BASE, DAY) * DAY;
		long joinAt = midnight - 30 * SECOND;
		long quitAt = midnight + 5 * SECOND;
		long firstHorizon = midnight + 10 * SECOND;
		insertEvent(projectId, "player.join", "night", joinAt, joinAt);
		assertThat(publisher.publish(projectId, KIND, Instant.ofEpochMilli(firstHorizon + 35 * SECOND)).outcome())
			.isEqualTo(Outcome.PUBLISHED);
		insertEvent(projectId, "player.quit", "night", quitAt, midnight + 60 * SECOND);

		PublicationResult correction = publisher.publish(projectId, KIND, Instant.ofEpochMilli(midnight + 12 * HOUR));

		assertThat(correction.outcome()).isEqualTo(Outcome.PUBLISHED);
		assertThat(correction.rowsWritten()).isEqualTo(1L);
		assertThat(correction.touchedDays())
			.containsExactly(Instant.ofEpochMilli(joinAt).atZone(ZoneOffset.UTC).toLocalDate());
		assertThat(visible(projectId, 2L)).singleElement()
			.satisfies((row) -> assertThat(row.endAt()).isEqualTo(quitAt));
	}

	/**
	 * Lists the sessions a reader pinned to one revision sees, across a window wide enough for the multi-day tests.
	 *
	 * @param projectId the project
	 * @param revision the pinned revision
	 * @return the visible versions
	 */
	private List<SessionRow> visible(UUID projectId, long revision) {
		return reader.visibleSessions(projectId, KIND, revision, 0L, BASE + 200_000 * SECOND);
	}

	private Instant receiptUntil(UUID projectId) {
		return actorKindRepository.findOfProject(projectId, KIND).orElseThrow().getReceiptUntil();
	}

	/**
	 * Enables the test kind for a new project with the lifecycle rules above.
	 */
	private UUID projectWithKind() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		String rules = objectMapper.writeValueAsString(RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, rules));
		return projectId;
	}

	private long rowCount(UUID projectId, String actorId, long revision) {
		GenericRecord record = client.queryAll("SELECT count() AS row_count FROM actor_sessions "
			+ "WHERE project_id = {projectId:UUID} AND actor_id = {actorId:String} AND publish_revision = {revision:UInt64}",
			Map.of("projectId", projectId.toString(), "actorId", actorId, "revision", revision)).getFirst();
		return record.getLong("row_count");
	}

	private void insertEvent(UUID projectId, String eventName, String actorId, long timestamp, long receivedAt) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + KIND + "', '" + eventName + "', '" + actorId
			+ "', '" + ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestamp)) + "', '"
			+ ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(receivedAt)) + "', 365, '{\"server\":\"s1\"}')")
			.join();
	}
}
