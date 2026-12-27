package cc.fascinated.prism.analytics.actor.service.session.replay;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent.Role;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.support.SessionStoreTestBase;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

class ReplayInputTests extends SessionStoreTestBase {

	private static final long SECOND = 1000L;
	/**
	 * The rows per page the tests read with. Small, so that the boundary cases sit inside a few rows, and the production
	 * page size is never needed to exercise paging.
	 */
	private static final int PAGE = 10;
	private static final String ACTOR_ID = "actor-1";
	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final TypeReference<Map<String, Object>> PROPERTIES = new TypeReference<>() {
	};
	private static final Stream STREAM = new Stream("backend", false, List.of("backend"), "player.join",
		"player.heartbeat", "player.quit", null, 60, new StreamKeys("server", null, 64, null, 300_000L, null));
	private static final ActorRules RULES = rules(null, STREAM);

	private final UUID projectId = UUID.randomUUID();

	/**
	 * The quit and the join of a reconnect share one millisecond and the page boundary falls between the rows of that
	 * millisecond, so the group has to be re-read whole for the quit to be fed before the join.
	 */
	@Test
	void aPageBoundaryInsideAGroupOfEqualTimestampsReplaysLikeOnePass() {
		int tieStart = PAGE - 2;
		insertRows(PAGE + 10, "number BETWEEN " + tieStart + " AND " + (tieStart + 3), tieStart,
			"multiIf(number = 0, 'player.join', number = " + tieStart + ", 'player.quit', number = " + (tieStart + 1)
				+ ", 'player.join', 'player.heartbeat')");

		List<SessionReplay.Result> paged = replay();

		assertThat(paged).isEqualTo(replayInOnePass());
	}

	/**
	 * A whole page of one timestamp has no earlier timestamp to cut at, so the group is read in full.
	 */
	@Test
	void aPageOfOneTimestampIsReadWhole() {
		insertRows(PAGE + 4, "true", 0, "if(number = 0, 'player.join', 'player.heartbeat')");

		assertThat(replay()).isEqualTo(replayInOnePass());
	}

	/**
	 * Two joins at one millisecond are ordered by the partition they join, so the replay does not depend on the order
	 * the store returns them in.
	 *
	 * @param reversed whether the tied joins are stored in the reverse of the order they are listed
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void aTieDifferingInAUsedKeyReplaysTheSameInEitherInsertOrder(boolean reversed) {
		List<String> tuples = new ArrayList<>(List.of(eventTuple("player.join", BASE, "{\"server\":\"b\"}"),
			eventTuple("player.join", BASE, "{\"server\":\"a\"}"), eventTuple("player.quit", BASE + 5 * SECOND, "{}")));
		if (reversed) {
			Collections.reverse(tuples);
		}
		insertEvents(tuples);

		assertThat(replay()).isEqualTo(replayInOnePass());
	}

	/**
	 * A used key holding any stored value type replays as the full properties do, and the awkward names on unused keys
	 * (dots, a backtick, a quote) neither break the query nor leak into the partition.
	 *
	 * @param value the JSON text of the used key's value
	 */
	@ParameterizedTest
	@ValueSource(strings = {"\"s1\"", "9007199254740993", "18446744073709551615", "-9223372036854775808", "1.25", "1.0",
		"1", "true", "null", "\"\"", "\"quote\\\"and'apostrophe \\u00e9\"", "{\"x\":1}", "[1,\"two\"]"})
	void awkwardValuesOfAUsedKeyReplayLikeTheFullProperties(String value) {
		insertEvents(List.of(eventTuple("player.join", BASE, "{\"server\":" + value
			+ ",\"c`d\":1,\"e\\\"f\":2,\"a.b\":3}"), eventTuple("player.quit", BASE + SECOND, "{\"zero\":0}")));

		assertThat(replay()).isEqualTo(replayInOnePass());
	}

	/**
	 * A stream that reads the partition, the grace and the activity report from different keys gets each of them, also
	 * from events that carry only some of the keys. A key left out of the read would silently change the sessions.
	 */
	@Test
	void everyKeyAStreamReadsReachesTheReplay() {
		Stream stream = new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat", "player.quit",
			null, 60, new StreamKeys("server", null, 64, "grace_ms", 300_000L,
				new ActivityWindow("active_ms", "window_ms", 60_000L)));
		insertEvents(List.of(
			eventTuple("player.join", BASE, "{\"world\":\"w1\",\"server\":\"a\",\"grace_ms\":5000}"),
			eventTuple("player.heartbeat", BASE + 30 * SECOND,
				"{\"world\":\"w1\",\"active_ms\":10000,\"window_ms\":30000}"),
			eventTuple("player.quit", BASE + 40 * SECOND, "{\"world\":\"w1\"}"),
			eventTuple("player.join", BASE + 50 * SECOND, "{\"world\":\"w1\",\"server\":\"b\"}"),
			eventTuple("player.join", BASE + 55 * SECOND, "{\"world\":\"w2\",\"server\":\"b\"}")));
		ActorRules rules = rules("world", stream);

		List<SessionReplay.Result> results = replay(rules);

		assertThat(results).isEqualTo(replayInOnePass(rules));
		assertThat(results.getFirst().sessions()).extracting(SessionInterval::partitionKey)
			.containsExactly("w1", "w1", "w2");
		assertThat(results.getFirst().sessions().getFirst().graceMillis()).isEqualTo(5_000L);
		assertThat(results.getFirst().sessions().getFirst().activeRanges()).isNotEmpty();
	}

	/**
	 * A batch read cut at any page size must replay each actor exactly as that actor replays alone in one page. The cuts
	 * cover a page ending inside an actor, exactly between two actors, inside a timestamp group, a group larger than the
	 * page, an actor without events, and actor IDs whose ClickHouse byte order differs from Java's string order.
	 *
	 * @param pageRows the rows per page
	 */
	@ParameterizedTest
	@ValueSource(ints = {1, 2, 3, 4, 5, 7})
	void pagingABatchNeverChangesTheReplayOfAnyActor(int pageRows) {
		List<String> actors = List.of("a-long", "b-pair", "c-group", "d-none", "\uFFFDfirst", "\uD83D\uDE00second");
		insertEvents(List.of(
			eventTuple("a-long", "player.join", BASE + 10 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("a-long", "player.join", BASE + 20 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("a-long", "player.join", BASE + 30 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("a-long", "player.join", BASE + 40 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("a-long", "player.quit", BASE + 50 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("b-pair", "player.join", BASE + 15 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("b-pair", "player.quit", BASE + 25 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("c-group", "player.join", BASE + 60 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("c-group", "player.join", BASE + 100 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("c-group", "player.quit", BASE + 100 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("c-group", "player.heartbeat", BASE + 100 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("\uFFFDfirst", "player.join", BASE + 200 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("\uFFFDfirst", "player.quit", BASE + 210 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("\uD83D\uDE00second", "player.join", BASE + 200 * SECOND, "{\"server\":\"s1\"}"),
			eventTuple("\uD83D\uDE00second", "player.quit", BASE + 205 * SECOND, "{\"server\":\"s1\"}")));

		Map<String, List<SessionReplay.Result>> batched = new ReplayInput(client, MAPPER, pageRows)
			.replayActors(projectId, KIND, actors, RULES, BASE - SECOND, horizon());

		assertThat(batched).containsOnlyKeys(actors);
		for (String actorId : actors) {
			List<SessionReplay.Result> alone = new ReplayInput(client, MAPPER, 1_000)
				.replayActors(projectId, KIND, List.of(actorId), RULES, BASE - SECOND, horizon()).get(actorId);
			assertThat(batched.get(actorId)).as(actorId).isEqualTo(alone);
		}
	}

	/**
	 * A kind with no mode has no replays, so every actor of the batch still gets a result, with no lanes.
	 */
	@Test
	void actorsOfAKindWithoutAModeGetNoReplays() {
		ActorRules noMode = new ActorRules(1, KIND, "Actor", Set.of(), new Identity("actor_id", ValueFormat.TEXT),
			Map.of(), null, Mode.NONE, List.of(), null, List.of(), List.of(), null);

		Map<String, List<SessionReplay.Result>> results = new ReplayInput(client, MAPPER, PAGE)
			.replayActors(projectId, KIND, List.of("a", "b"), noMode, BASE - SECOND, horizon());

		assertThat(results).containsOnlyKeys("a", "b");
		assertThat(results.values()).allSatisfy((replays) -> assertThat(replays).isEmpty());
	}

	private static ActorRules rules(String partition, Stream stream) {
		return new ActorRules(1, KIND, "Actor", Set.of(), new Identity("actor_id", ValueFormat.TEXT), Map.of(), partition,
			Mode.LIFECYCLE, List.of(stream), null, List.of(), List.of(), null);
	}

	/**
	 * Stores rows a second apart, except the rows that match the tie condition, which all take the timestamp of one
	 * second index. Every row also carries properties the replay never reads; they are the same for every row of a tie,
	 * so the full properties order a tie the same way the used keys do.
	 *
	 * @param count the rows to store
	 * @param tieCondition the SQL condition on {@code number} that selects the rows sharing one timestamp
	 * @param tieIndex the second index every tied row takes
	 * @param eventName the SQL expression for the event name of a row
	 */
	private void insertRows(int count, String tieCondition, int tieIndex, String eventName) {
		String milliseconds = "toInt64(" + BASE + " + if(" + tieCondition + ", " + tieIndex + ", number) * " + SECOND
			+ ")";
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) SELECT '" + projectId + "', '" + KIND + "', " + eventName + ", '" + ACTOR_ID
			+ "', fromUnixTimestamp64Milli(" + milliseconds + "), fromUnixTimestamp64Milli(" + milliseconds
			+ "), 3650, CAST(concat('{\"server\":\"s1\",\"noise\":\"', toString(" + milliseconds
			+ "), '\",\"a.b\":2,\"c`d\":{\"x\":1}}') AS JSON) FROM numbers(" + count + ")").join();
	}

	private String eventTuple(String eventName, long at, String properties) {
		return eventTuple(ACTOR_ID, eventName, at, properties);
	}

	private String eventTuple(String actorId, String eventName, long at, String properties) {
		return "('" + projectId + "', '" + KIND + "', '" + eventName + "', '" + actorId + "', fromUnixTimestamp64Milli("
			+ at + "), fromUnixTimestamp64Milli(" + at + "), 3650, CAST(" + ClickHouseSql.literal(properties)
			+ " AS JSON))";
	}

	private void insertEvents(List<String> tuples) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES " + String.join(", ", tuples)).join();
	}

	private List<SessionReplay.Result> replay() {
		return replay(RULES);
	}

	private List<SessionReplay.Result> replay(ActorRules rules) {
		return new ReplayInput(client, MAPPER, PAGE).replayActors(projectId, KIND, List.of(ACTOR_ID), rules, BASE - SECOND,
			horizon()).get(ACTOR_ID);
	}

	private List<SessionReplay.Result> replayInOnePass() {
		return replayInOnePass(RULES);
	}

	/**
	 * Replays the stored rows in one pass, read without a page limit and with their full properties, as the reference
	 * the paged read must match.
	 *
	 * @param rules the rules to replay under, with one stream
	 * @return the result of the stream
	 */
	private List<SessionReplay.Result> replayInOnePass(ActorRules rules) {
		List<ReplayEvent> events = new ArrayList<>();
		for (GenericRecord record : client.queryAll("SELECT toUnixTimestamp64Milli(timestamp) AS at_ms, "
			+ "toUnixTimestamp64Milli(received_at) AS received_ms, event_name, toJSONString(properties) AS properties_json "
			+ "FROM events WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString()))) {
			Map<String, Object> properties = MAPPER.readValue(record.getString("properties_json"), PROPERTIES);
			String partitionKey = rules.partition() == null ? "" : properties.get(rules.partition()).toString();
			events.add(new ReplayEvent(record.getLong("at_ms"), record.getLong("received_ms"),
				roleOf(record.getString("event_name")), partitionKey, properties));
		}
		events.sort(ReplayEvent.ORDER);
		SessionReplay replay = new SessionReplay(rules, rules.streams().getFirst());
		replay.feed(events);
		return List.of(replay.finish(horizon()));
	}

	/**
	 * A horizon after every event the tests store, so no test cuts events by the horizon.
	 *
	 * @return the horizon in epoch milliseconds
	 */
	private static long horizon() {
		return BASE + 1_000 * SECOND;
	}

	private static Role roleOf(String eventName) {
		return switch (eventName) {
			case "player.join" -> Role.JOIN;
			case "player.quit" -> Role.QUIT;
			default -> Role.HEARTBEAT;
		};
	}
}
