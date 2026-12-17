package cc.fascinated.prism.analytics.actor.service.maintenance;

import java.time.Duration;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests the fence around actor data and the retention change that uses it. Rows are placed relative to the real clock,
 * never at fixed dates, and the retention values stay within the 1825-day limit, so nothing depends on when it runs.
 */
class ActorMaintenanceTests extends IntegrationTestBase {

	@Test
	void regressionDefaultFenceDrainCoversTheAsyncInsertBuffer() {
		Binder binder = new Binder(new MapConfigurationPropertySource());
		ActorBuildProperties actorBuild = binder.bindOrCreate("prism.actor-build", ActorBuildProperties.class);
		ClickHouseProperties clickHouse = binder.bindOrCreate("prism.clickhouse", ClickHouseProperties.class);

		assertThat(actorBuild.asyncFlushAllowance()).as("the maintenance drain must cover accepted async writes")
			.isGreaterThanOrEqualTo(clickHouse.asyncInsertBusyTimeout());
	}

	@Test
	void fenceDrainWaitsAtLeastTheAsyncInsertBusyTimeout() {
		Duration busyTimeout = clickHouseProperties.asyncInsertBusyTimeout();

		long startedAt = System.nanoTime();
		actorMaintenance.fence(UUID.randomUUID());

		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isGreaterThanOrEqualTo(busyTimeout);
	}

	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(), List.of());

	@Autowired
	private ActorMaintenance actorMaintenance;

	@Autowired
	private ClickHouseProperties clickHouseProperties;

	@Autowired
	private ProjectCleanupService projectCleanupService;

	@Autowired
	private ActorKindRepository actorKindRepository;

	@Autowired
	private ActorDayBackfillService actorDayBackfillService;

	@Autowired
	private ActorActivityNames actorActivityNames;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private Client client;

	@Test
	void aFenceBumpsTheEpochRejectsIngestAndIsNoOpWhenRepeated() {
		UUID projectId = projectWithKind(365);
		long epoch = kind(projectId).getEpoch();

		actorMaintenance.fence(projectId);
		assertThat(kind(projectId).isFenced()).isTrue();
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 1);
		assertThatThrownBy(() -> actorMaintenance.requireOpen(projectId))
			.isInstanceOfSatisfying(ApiException.class, (exception) -> assertThat(exception.getCode())
				.isEqualTo("project_maintenance"));

		actorMaintenance.fence(projectId);
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 1);

		actorMaintenance.unfence(projectId);
		assertThat(kind(projectId).isFenced()).isFalse();
		assertThat(kind(projectId).getEpoch()).isEqualTo(epoch + 2);
		actorMaintenance.requireOpen(projectId);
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
	}

	@Test
	void aRetentionIncreaseDoesNotBringBackRowsTheOldRetentionExpired() {
		UUID projectId = projectWithKind(30);
		insertEvent(projectId, "player.join", "expired", daysAgo(40), 30);
		insertEvent(projectId, "player.join", "kept", daysAgo(10), 30);
		jdbcTemplate.update("UPDATE projects SET retention_days = 365 WHERE id = ?", projectId);

		projectCleanupService.applyRetention(projectId);

		assertThat(eventCount(projectId, "expired")).isZero();
		assertThat(eventCount(projectId, "kept")).isEqualTo(1L);
	}

	@Test
	void aRetentionChangeReconcilesOnlyTheChangedProject() {
		UUID changed = projectWithKind(365);
		UUID untouchedA = projectWithKind(365);
		UUID untouchedB = projectWithKind(365);
		for (UUID projectId : List.of(changed, untouchedA, untouchedB)) {
			insertEvent(projectId, "player.join", "old", daysAgo(10), 365);
			insertEvent(projectId, "player.join", "recent", daysAgo(1), 365);
			actorDayBackfillService.backfillUnit(projectId, KIND,
				YearMonth.from(LocalDate.now(ZoneOffset.UTC).minusDays(10)), LocalDate.now(ZoneOffset.UTC));
		}
		String untouchedBefore = actorDayDigest(untouchedA) + actorDayDigest(untouchedB);
		assertThat(actorDayRows(changed)).isEqualTo(2L);

		jdbcTemplate.update("UPDATE projects SET retention_days = 5 WHERE id = ?", changed);
		projectCleanupService.applyRetention(changed);

		assertThat(actorDayRows(changed)).isEqualTo(1L);
		assertThat(actorDayDigest(untouchedA) + actorDayDigest(untouchedB)).isEqualTo(untouchedBefore);
	}

	/**
	 * A retry of a retention change that already completed changes nothing: the same rows remain and the fence is lifted.
	 */
	@Test
	void aRepeatedRetentionChangeLeavesTheSameRows() {
		UUID projectId = projectWithKind(365);
		insertEvent(projectId, "player.join", "old", daysAgo(10), 365);
		insertEvent(projectId, "player.join", "recent", daysAgo(1), 365);
		jdbcTemplate.update("UPDATE projects SET retention_days = 5 WHERE id = ?", projectId);
		projectCleanupService.applyRetention(projectId);
		String afterFirstRun = actorDayDigest(projectId) + eventCount(projectId, "recent");

		projectCleanupService.applyRetention(projectId);

		assertThat(actorDayDigest(projectId) + eventCount(projectId, "recent")).isEqualTo(afterFirstRun);
		assertThat(kind(projectId).isFenced()).isFalse();
	}

	/**
	 * Deleting a project removes its events, first-touch states and bindings of every revision, and the project row
	 * goes only after the counts are verified.
	 */
	@Test
	void deletionRemovesEveryRelationOfTheProject() {
		UUID projectId = projectWithKind(365);
		client.execute("INSERT INTO actor_touch_bindings (project_id, actor_kind, revision, event_name, dimension) "
			+ "VALUES ('" + projectId + "', '" + KIND + "', 1, 'network.join', 'country'), ('" + projectId + "', '"
			+ KIND + "', 2, 'network.join', 'country')").join();
		insertEvent(projectId, "network.join", "a1", daysAgo(3), 365);
		assertThat(firstTouchRows(projectId)).isPositive();
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = now() WHERE id = ?", projectId);

		projectCleanupService.deleteProject(projectId);

		assertThat(eventCount(projectId, "a1")).isZero();
		assertThat(firstTouchRows(projectId)).isZero();
		assertThat(client.queryAll("SELECT count() AS row_count FROM actor_touch_bindings "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString())).getFirst()
			.getLong("row_count")).isZero();
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM projects WHERE id = ?", Integer.class, projectId))
			.isZero();
	}

	/**
	 * Creates a project with one enabled actor kind and the given retention.
	 *
	 * @param retentionDays the project's retention in days
	 * @return the project
	 */
	private UUID projectWithKind(int retentionDays) {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, retentionDays, false);
		String rules = objectMapper.writeValueAsString(RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, rules));
		actorActivityNames.publish(projectId, KIND, 1L, RULES);
		return projectId;
	}

	private ActorKindRow kind(UUID projectId) {
		return actorKindRepository.findOfProject(projectId, KIND).orElseThrow();
	}

	private static long daysAgo(int days) {
		return Instant.now().minus(days, ChronoUnit.DAYS).toEpochMilli();
	}

	private long eventCount(UUID projectId, String actorId) {
		return client.queryAll("SELECT count() AS row_count FROM events WHERE project_id = {projectId:UUID} "
			+ "AND actor_id = {actorId:String}", Map.of("projectId", projectId.toString(), "actorId", actorId))
			.getFirst().getLong("row_count");
	}

	private long firstTouchRows(UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_first_touch "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString())).getFirst()
			.getLong("row_count");
	}

	private long actorDayRows(UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_day FINAL WHERE project_id = {projectId:UUID}",
			Map.of("projectId", projectId.toString())).getFirst().getLong("row_count");
	}

	/**
	 * Digests every merged {@code actor_day} row of a project, so two projects can be compared without reading them.
	 *
	 * @param projectId the project
	 * @return the row count and digest, joined
	 */
	private String actorDayDigest(UUID projectId) {
		GenericRecord record = client.queryAll("SELECT count() AS row_count, toString(cityHash64(arrayStringConcat("
			+ "arraySort(groupArray(concat(actor_kind, '|', toString(day), '|', event_name, '|', actor_id, '|', "
			+ "toString(first_at), '|', toString(last_at), '|', toString(retention_days)))), ','))) AS digest "
			+ "FROM actor_day FINAL WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString()))
			.getFirst();
		return record.getLong("row_count") + ":" + record.getString("digest");
	}

	private void insertEvent(UUID projectId, String eventName, String actorId, long timestampMillis, int retentionDays) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + KIND + "', '" + eventName + "', '" + actorId
			+ "', '" + ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestampMillis)) + "', '"
			+ ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestampMillis)) + "', " + retentionDays
			+ ", '{\"server\":\"s1\"}')").join();
	}
}
