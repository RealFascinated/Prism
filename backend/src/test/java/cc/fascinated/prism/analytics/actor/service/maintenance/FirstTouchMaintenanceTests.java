package cc.fascinated.prism.analytics.actor.service.maintenance;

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
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ClickHouseMutations;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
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
	private static final String OTHER_KIND = "party";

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
		insertJoin(projectId, KIND, "a1", daysAgo(10), 365, "{\"join_host\":\"first.example\",\"country\":\"GB\"}");
		insertJoin(projectId, KIND, "a1", daysAgo(5), 365, "{\"join_host\":\"second.example\",\"country\":\"FR\"}");

		firstTouchMaintenance.install(projectId);

		Map<String, String> touches = touches(projectId, KIND, "a1");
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
		insertJoin(projectId, KIND, "a2", daysAgo(10), 365, "{\"join_host\":\"dup.example\"}");

		firstTouchMaintenance.install(projectId);
		firstTouchMaintenance.install(projectId);
		Map<String, String> beforeMerge = touches(projectId, KIND, "a2");
		client.execute("OPTIMIZE TABLE actor_first_touch FINAL").join();

		assertThat(beforeMerge.get("join_host")).isEqualTo("1:dup.example");
		assertThat(touches(projectId, KIND, "a2")).isEqualTo(beforeMerge);
	}

	/**
	 * An earlier event that arrives after a first touch was installed replaces it on the next install, because the first
	 * touch is the earliest retained event by its timestamp, not by arrival.
	 */
	@Test
	void lateEarlierActivityReplacesTheFirstTouchOnTheNextInstall() {
		UUID projectId = minecraftProject(365);
		insertJoin(projectId, KIND, "a7", daysAgo(5), 365, "{\"join_host\":\"later.example\"}");
		firstTouchMaintenance.install(projectId);
		assertThat(touches(projectId, KIND, "a7").get("join_host")).isEqualTo("1:later.example");

		insertJoin(projectId, KIND, "a7", daysAgo(10), 365, "{\"join_host\":\"earlier.example\"}");
		firstTouchMaintenance.install(projectId);

		assertThat(touches(projectId, KIND, "a7").get("join_host")).isEqualTo("1:earlier.example");
	}

	/**
	 * Two events with the same timestamp and receipt time resolve to the same first touch on every install and after the
	 * parts merge, because the tie is broken by a hash of the properties rather than by arrival order.
	 */
	@Test
	void tiedReceiptsResolveToTheSameTouchOnEveryInstall() {
		UUID projectId = minecraftProject(365);
		long timestampMillis = daysAgo(10);
		insertJoin(projectId, KIND, "a8", timestampMillis, 365, "{\"join_host\":\"tie-a.example\"}");
		insertJoin(projectId, KIND, "a8", timestampMillis, 365, "{\"join_host\":\"tie-b.example\"}");

		firstTouchMaintenance.install(projectId);
		String firstInstall = touches(projectId, KIND, "a8").get("join_host");
		firstTouchMaintenance.install(projectId);
		client.execute("OPTIMIZE TABLE actor_first_touch FINAL").join();

		assertThat(firstInstall).isIn("1:tie-a.example", "1:tie-b.example");
		assertThat(touches(projectId, KIND, "a8").get("join_host")).isEqualTo(firstInstall);
	}

	/**
	 * Installing one kind fills only that kind's first touches, even when another kind of the same project has an actor
	 * with the same id and its own first-activity event.
	 */
	@Test
	void anotherKindOfTheSameActorKeepsItsOwnFirstTouch() {
		UUID projectId = minecraftProject(365);
		enableKind(projectId, OTHER_KIND);
		insertJoin(projectId, KIND, "a9", daysAgo(10), 365, "{\"join_host\":\"mine.example\"}");
		insertJoin(projectId, OTHER_KIND, "a9", daysAgo(20), 365, "{\"join_host\":\"theirs.example\"}");

		firstTouchMaintenance.install(projectId);

		assertThat(touches(projectId, KIND, "a9").get("join_host")).isEqualTo("1:mine.example");
		assertThat(touches(projectId, OTHER_KIND, "a9").get("join_host")).isEqualTo("1:theirs.example");
	}

	/**
	 * A shrink removes the winner that expired, and the next earliest retained event becomes the first touch.
	 */
	@Test
	void shrinkingRetentionReseedsAKeyWhoseWinnerExpired() {
		UUID projectId = minecraftProject(365);
		insertJoin(projectId, KIND, "a3", daysAgo(40), 365, "{\"join_host\":\"old.example\"}");
		insertJoin(projectId, KIND, "a3", daysAgo(10), 365, "{\"join_host\":\"kept.example\"}");
		firstTouchMaintenance.install(projectId);
		assertThat(touches(projectId, KIND, "a3").get("join_host")).isEqualTo("1:old.example");

		jdbcTemplate.update("UPDATE projects SET retention_days = 30 WHERE id = ?", projectId);
		projectCleanupService.applyRetention(projectId);

		assertThat(touches(projectId, KIND, "a3").get("join_host")).isEqualTo("1:kept.example");
	}

	/**
	 * An extension never invents a first touch for a key whose earlier history was already removed: the key keeps its gap.
	 */
	@Test
	void extendingRetentionPreservesAGapInsteadOfReseeding() {
		UUID projectId = minecraftProject(5);
		insertJoin(projectId, KIND, "a4", daysAgo(3), 5, "{\"join_host\":\"later.example\"}");
		firstTouchMaintenance.install(projectId);
		new ClickHouseMutations(client).run("ALTER TABLE actor_first_touch DELETE WHERE project_id = "
			+ "{projectId:UUID}", Map.of("projectId", projectId.toString()));
		assertThat(touches(projectId, KIND, "a4")).isEmpty();

		jdbcTemplate.update("UPDATE projects SET retention_days = 365 WHERE id = ?", projectId);
		projectCleanupService.applyRetention(projectId);

		assertThat(touches(projectId, KIND, "a4")).isEmpty();
	}

	/**
	 * A project with no first-activity event in its pack installs no bindings, so no first touch is ever written.
	 */
	@Test
	void aPackWithoutAFirstActivityEventInstallsNothing() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 365, false);
		enableKind(projectId, KIND);
		insertJoin(projectId, KIND, "a5", daysAgo(10), 365, "{\"join_host\":\"generic.example\"}");

		firstTouchMaintenance.install(projectId);

		assertThat(bindingRows(projectId)).isZero();
		assertThat(touches(projectId, KIND, "a5")).isEmpty();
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
		enableKind(projectId, KIND);
		return projectId;
	}

	/**
	 * Enables an actor kind that acquires {@code join_host} and {@code country}.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 */
	private void enableKind(UUID projectId, String kind) {
		String rules = objectMapper.writeValueAsString(rulesFor(kind));
		new TransactionTemplate(transactionManager).executeWithoutResult(
			(status) -> actorKindRepository.insertIfAbsent(projectId, kind, rules));
		actorActivityNames.publish(projectId, kind, 1L, rulesFor(kind));
	}

	/**
	 * Builds the rules of a kind that acquires {@code join_host} and {@code country}.
	 *
	 * @param kind the actor kind
	 * @return the rules at revision 1
	 */
	private static ActorRules rulesFor(String kind) {
		return new ActorRules(1, kind, "Player", Set.of(), new Identity("actor_id", ValueFormat.TEXT), Map.of(), null,
			Mode.LIFECYCLE,
			List.of(new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit",
				null, 60, new StreamKeys("server", null, 64, null, 300_000L, null))), null, List.of(),
			List.of(new Acquisition("join_host", ValueFormat.DNS, 253, null),
				new Acquisition("country", ValueFormat.ISO_ALPHA2, 2, null)));
	}

	private static long daysAgo(int days) {
		return Instant.now().minus(days, ChronoUnit.DAYS).toEpochMilli();
	}

	/**
	 * Inserts a first-activity event with an explicit receipt time, so two events can tie on both times.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind of the event
	 * @param actorId the actor
	 * @param timestampMillis the event time
	 * @param retentionDays the retention the event is stored under
	 * @param properties the event properties as JSON
	 */
	private void insertJoin(UUID projectId, String actorKind, String actorId, long timestampMillis, int retentionDays,
		String properties) {
		String timestamp = ClickHouseTimestamps.FORMATTER.format(Instant.ofEpochMilli(timestampMillis));
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + actorKind + "', '" + FIRST_ACTIVITY_EVENT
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
	 * @param actorKind the actor kind
	 * @param actorId the actor
	 * @return the touch per dimension, empty when the actor has none
	 */
	private Map<String, String> touches(UUID projectId, String actorKind, String actorId) {
		List<GenericRecord> records = client.queryAll("SELECT dimension, "
			+ "concat(toString(tupleElement(argMinMerge(first_state), 1)), ':', tupleElement(argMinMerge(first_state), 2)) "
			+ "AS touch FROM actor_first_touch WHERE project_id = {projectId:UUID} "
			+ "AND actor_kind = {actorKind:String} AND actor_id = {actorId:String} AND revision = 1 GROUP BY dimension",
			Map.of("projectId", projectId.toString(), "actorKind", actorKind, "actorId", actorId));
		Map<String, String> touches = new HashMap<>();
		for (GenericRecord record : records) {
			touches.put(record.getString("dimension"), record.getString("touch"));
		}
		return touches;
	}
}
