package cc.fascinated.prism.analytics.actor.service.maintenance;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.tenancy.project.model.ProjectRetention;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FirstTouchTests {

	private static final String KIND = "player";
	private static final String TRIGGER = "network.join";
	private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
	/** Relative to now so the rows stay inside the longest retention, which keeps the TTL from expiring them. */
	private static final LocalDateTime NOW = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS);
	private static final String EARLY = TIMESTAMP_FORMAT.format(NOW.minusDays(10));
	private static final String LATE = TIMESTAMP_FORMAT.format(NOW.minusDays(5));
	private static final String RECEIVED = TIMESTAMP_FORMAT.format(NOW.minusDays(3));
	private static final int RETENTION_DAYS = ProjectRetention.MAX_DAYS;

	private static ClickHouseTestDatabase database;

	private static Client client;

	private final UUID projectA = UUID.randomUUID();

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@BeforeEach
	void migrateFreshSchema() {
		database.clear();
		bind(projectA, 1, "join_host", "country", "platform");
	}

	/**
	 * A missing key is an observed state, so a later event that carries the key cannot fill an unknown first touch.
	 */
	@Test
	void missingFirstTouchStaysMissingWhenLaterEventCarriesIt() {
		insertEvents(row(projectA, "a1", EARLY, "{}"), row(projectA, "a1", LATE,
			"{\"join_host\":\"late.example\",\"country\":\"GB\"}"));

		Map<String, String> touches = touches(projectA, "a1");
		assertThat(touches.get("join_host")).isEqualTo("0:");
		assertThat(touches.get("country")).isEqualTo("0:");
	}

	/**
	 * Earlier activity that arrives after later activity still wins, because the state orders by event time.
	 */
	@Test
	void lateArrivingEarlierActivityWins() {
		insertEvents(row(projectA, "a2", LATE, "{\"join_host\":\"second.example\"}"));
		insertEvents(row(projectA, "a2", EARLY, "{\"join_host\":\"first.example\"}"));

		assertThat(touches(projectA, "a2").get("join_host")).isEqualTo("1:first.example");
	}

	/**
	 * Events with identical timestamps and receipts resolve by payload digest, so the winner does not depend on the
	 * order the rows arrived in.
	 */
	@Test
	void tiedReceiptsResolveIndependentOfArrivalOrder() {
		String first = row(projectA, "a3", EARLY, "{\"join_host\":\"one.example\"}");
		String second = row(projectA, "a4", EARLY, "{\"join_host\":\"two.example\"}");
		insertEvents(first, second);
		insertEvents(row(projectA, "a3", EARLY, "{\"join_host\":\"two.example\"}"));
		insertEvents(row(projectA, "a4", EARLY, "{\"join_host\":\"one.example\"}"));

		String forward = touches(projectA, "a3").get("join_host");
		String reverse = touches(projectA, "a4").get("join_host");
		assertThat(forward).startsWith("1:");
		assertThat(reverse).isEqualTo(forward);
	}

	/**
	 * Duplicate inserts are merge-safe: the value and first time are the same before and after the parts merge.
	 */
	@Test
	void repeatedInsertsAgreeBeforeAndAfterMerge() {
		String event = row(projectA, "a5", EARLY, "{\"join_host\":\"dup.example\"}");
		insertEvents(event);
		insertEvents(event);

		Map<String, String> beforeMerge = touches(projectA, "a5");
		client.execute("OPTIMIZE TABLE actor_first_touch FINAL").join();
		Map<String, String> afterMerge = touches(projectA, "a5");

		assertThat(beforeMerge.get("join_host")).isEqualTo("1:dup.example");
		assertThat(afterMerge).isEqualTo(beforeMerge);
	}

	private void bind(UUID projectId, int revision, String... dimensions) {
		StringBuilder values = new StringBuilder();
		for (String dimension : dimensions) {
			if (!values.isEmpty()) {
				values.append(", ");
			}
			values.append("('").append(projectId).append("', '").append(KIND).append("', ").append(revision)
				.append(", '").append(TRIGGER).append("', '").append(dimension).append("')");
		}
		client.execute("INSERT INTO actor_touch_bindings (project_id, actor_kind, revision, event_name, dimension) VALUES "
			+ values).join();
	}

	private static String row(UUID projectId, String actorId, String timestamp, String properties) {
		return row(projectId, actorId, timestamp, properties, KIND, RETENTION_DAYS);
	}

	private static String row(UUID projectId, String actorId, String timestamp, String properties, String kind) {
		return row(projectId, actorId, timestamp, properties, kind, RETENTION_DAYS);
	}

	private static String row(UUID projectId, String actorId, String timestamp, String properties, String kind,
		int retentionDays) {
		return "('" + projectId + "', '" + kind + "', '" + TRIGGER + "', '" + actorId + "', '" + timestamp + "', '"
			+ RECEIVED + "', " + retentionDays + ", '" + properties + "')";
	}

	private static void insertEvents(String... rows) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES " + String.join(", ", rows)).join();
	}

	/**
	 * Reads the merged first touch of each dimension for one actor, as {@code present:value}, through the aggregate
	 * merge that readers use.
	 */
	private static Map<String, String> touches(UUID projectId, String actorId) {
		List<GenericRecord> records = client.queryAll("SELECT dimension, "
			+ "concat(toString(tupleElement(argMinMerge(first_state), 1)), ':', tupleElement(argMinMerge(first_state), 2)) "
			+ "AS touch FROM actor_first_touch "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id = {actorId:String} "
			+ "AND revision = 1 GROUP BY dimension",
			Map.of("projectId", projectId.toString(), "actorKind", KIND, "actorId", actorId));
		Map<String, String> touches = new HashMap<>();
		for (GenericRecord record : records) {
			touches.put(record.getString("dimension"), record.getString("touch"));
		}
		return touches;
	}
}
