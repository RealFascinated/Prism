package cc.fascinated.prism.analytics.actor.service;

import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseTimestamps;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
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

/**
 * Tests the first-touch installation and repair on a Minecraft project, whose pack declares {@code network.join} as the
 * first-activity event with the {@code join_host} and {@code country} acquisition keys. Event times are placed relative
 * to the real clock and stay inside the retention each test sets, so nothing depends on when the suite runs.
 */
class FirstTouchMaintenanceTests extends IntegrationTestBase {

	private static final String FIRST_ACTIVITY_EVENT = "network.join";
	private static final ActorRules RULES = new ActorRules(1, KIND, "Player", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE,
		List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit", null,
			60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(),
		List.of(new Acquisition("join_host", ValueFormat.DNS, 253, null),
			new Acquisition("country", ValueFormat.ISO_ALPHA2, 2, null)));

	@Autowired
	private FirstTouchMaintenance firstTouchMaintenance;

	@Autowired
	private ProjectCleanupService projectCleanupService;

	@Autowired
	private ActorKindRepository actorKindRepository;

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

	@Autowired
	private ClickHouseMutations mutations;

	/**
	 * Installing the bindings and filling the first touches yields the earliest qualifying event's value.
	 */
	@Test
	void installFillsTheFirstTouchFromTheRetainedEvents() {
		UUID projectId = minecraftProject(365);
		insertJoin(projectId, "a1", daysAgo(10), 365, "{\"join_host\":\"first.example\",\"country\":\"GB\"}");
		insertJoin(projectId, "a1", daysAgo(5), 365, "{\"join_host\":\"second.example\",\"country\":\"FR\"}");

		firstTouchMaintenance.install(projectId);

		Map<String, String> touches = touches(projectId, "a1");
		assertThat(touches.get("join_host")).isEqualTo("1:first.example");
		assertThat(touches.get("country")).isEqualTo("1:GB");
		assertThat(bindingRows(projectId)).isEqualTo(2L);
	}

	/**
	 * A second install adds duplicate bindings and refills the same states, and both read the same before and after the
	 * parts merge.
	 */
	@Test
	void repeatedInstallAgreesBeforeAndAfterMerge() {
		UUID projectId = minecraftProject(365);
		insertJoin(projectId, "a2", daysAgo(10), 365, "{\"join_host\":\"dup.example\"}");

		firstTouchMaintenance.install(projectId);
		firstTouchMaintenance.install(projectId);
		Map<String, String> beforeMerge = touches(projectId, "a2");
		client.execute("OPTIMIZE TABLE actor_first_touch FINAL").join();

		assertThat(beforeMerge.get("join_host")).isEqualTo("1:dup.example");
		assertThat(touches(projectId, "a2")).isEqualTo(beforeMerge);
	}

	/**
	 * A shrink removes the winner that expired, and the next earliest retained event becomes the first touch.
	 */
	@Test
	void shrinkingRetentionReseedsAKeyWhoseWinnerExpired() {
		UUID projectId = minecraftProject(365);
		insertJoin(projectId, "a3", daysAgo(40), 365, "{\"join_host\":\"old.example\"}");
		insertJoin(projectId, "a3", daysAgo(10), 365, "{\"join_host\":\"kept.example\"}");
		firstTouchMaintenance.install(projectId);
		assertThat(touches(projectId, "a3").get("join_host")).isEqualTo("1:old.example");

		jdbcTemplate.update("UPDATE projects SET retention_days = 30 WHERE id = ?", projectId);
		projectCleanupService.applyRetention(projectId);

		assertThat(touches(projectId, "a3").get("join_host")).isEqualTo("1:kept.example");
	}

	/**
	 * An extension never invents a first touch for a key whose earlier history was already removed: the key keeps its gap.
	 */
	@Test
	void extendingRetentionPreservesAGapInsteadOfReseeding() {
		UUID projectId = minecraftProject(5);
		insertJoin(projectId, "a4", daysAgo(3), 5, "{\"join_host\":\"later.example\"}");
		firstTouchMaintenance.install(projectId);
		new ClickHouseMutations(client).run("ALTER TABLE actor_first_touch DELETE WHERE project_id = "
			+ "{projectId:UUID}", Map.of("projectId", projectId.toString()));
		assertThat(touches(projectId, "a4")).isEmpty();

		jdbcTemplate.update("UPDATE projects SET retention_days = 365 WHERE id = ?", projectId);
		projectCleanupService.applyRetention(projectId);

		assertThat(touches(projectId, "a4")).isEmpty();
	}

	/**
	 * A project with no first-activity event in its pack installs no bindings, so no first touch is ever written.
	 */
	@Test
	void aPackWithoutAFirstActivityEventInstallsNothing() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		String rules = objectMapper.writeValueAsString(RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, rules));
		insertJoin(projectId, "a5", daysAgo(10), 365, "{\"join_host\":\"generic.example\"}");

		firstTouchMaintenance.install(projectId);

		assertThat(bindingRows(projectId)).isZero();
		assertThat(touches(projectId, "a5")).isEmpty();
	}

	/**
	 * Creates a Minecraft project with one enabled kind that acquires {@code join_host} and {@code country}.
	 *
	 * @param retentionDays the project's retention in days
	 * @return the project
	 */
	private UUID minecraftProject(int retentionDays) {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, retentionDays, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", projectId);
		String rules = objectMapper.writeValueAsString(RULES);
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, KIND, rules));
		actorActivityNames.publish(projectId, KIND, 1L, RULES);
		return projectId;
	}

	private static long daysAgo(int days) {
		return Instant.now().minus(days, ChronoUnit.DAYS).toEpochMilli();
	}

	private void insertJoin(UUID projectId, String actorId, long timestampMillis, int retentionDays, String properties) {
		String timestamp = ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestampMillis));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + KIND + "', '" + FIRST_ACTIVITY_EVENT
			+ "', '" + actorId + "', '" + timestamp + "', '" + timestamp + "', " + retentionDays + ", '" + properties
			+ "')").join();
	}

	private long bindingRows(UUID projectId) {
		return client.queryAll("SELECT count() AS row_count FROM actor_touch_bindings "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString())).getFirst()
			.getLong("row_count");
	}

	/**
	 * Reads the merged first touch of each dimension for one actor, as {@code present:value}.
	 *
	 * @param projectId the project
	 * @param actorId the actor
	 * @return the touch per dimension, empty when the actor has none
	 */
	private Map<String, String> touches(UUID projectId, String actorId) {
		List<GenericRecord> records = client.queryAll("SELECT dimension, "
			+ "concat(toString(tupleElement(argMinMerge(first_state), 1)), ':', tupleElement(argMinMerge(first_state), 2)) "
			+ "AS touch FROM actor_first_touch WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String} AND actor_id = {actorId:String} AND revision = 1 GROUP BY dimension",
			Map.of("projectId", projectId.toString(), "actorKind", KIND, "actorId", actorId));
		Map<String, String> touches = new HashMap<>();
		for (GenericRecord record : records) {
			touches.put(record.getString("dimension"), record.getString("touch"));
		}
		return touches;
	}
}
