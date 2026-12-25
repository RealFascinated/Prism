package cc.fascinated.prism.analytics.actor.service.session;

import static cc.fascinated.prism.support.SessionFixtures.BASE;
import static cc.fascinated.prism.support.SessionFixtures.KIND;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.session.ReplayEvent.Role;
import cc.fascinated.prism.support.SessionStoreTestBase;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ReplayInputTests extends SessionStoreTestBase {

	private static final long SECOND = 1000L;
	private static final int PAGE = ReplayInput.PAGE_SIZE_LIMIT;
	private static final String ACTOR_ID = "actor-1";
	private static final Stream STREAM = new Stream("backend", false, List.of("backend"), "player.join",
		"player.heartbeat", "player.quit", null, 60, new StreamKeys("server", null, 64, null, 300_000L, null));
	private static final ActorRules RULES = new ActorRules(1, KIND, "Actor", Set.of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.LIFECYCLE, List.of(STREAM), null, List.of(),
		List.of(), null);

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
	 * Stores rows a second apart, except the rows that match the tie condition, which all take the timestamp of one
	 * second index.
	 *
	 * @param count the rows to store
	 * @param tieCondition the SQL condition on {@code number} that selects the rows sharing one timestamp
	 * @param tieIndex the second index every tied row takes
	 * @param eventName the SQL expression for the event name of a row
	 */
	private void insertRows(int count, String tieCondition, int tieIndex, String eventName) {
		String timestamp = "fromUnixTimestamp64Milli(toInt64(" + BASE + " + if(" + tieCondition + ", " + tieIndex
			+ ", number) * " + SECOND + "))";
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) SELECT '" + projectId + "', '" + KIND + "', " + eventName + ", '" + ACTOR_ID
			+ "', " + timestamp + ", " + timestamp + ", 3650, CAST('{\"server\":\"s1\"}' AS JSON) FROM numbers(" + count
			+ ")").join();
	}

	private List<SessionReplay.Result> replay() {
		return new ReplayInput(client, new ObjectMapper()).replayActor(projectId, KIND, ACTOR_ID, RULES, BASE - SECOND,
			horizon());
	}

	/**
	 * Replays the stored rows in one pass, read without a page limit, as the reference the paged read must match.
	 */
	private List<SessionReplay.Result> replayInOnePass() {
		List<ReplayEvent> events = new ArrayList<>();
		for (GenericRecord record : client.queryAll("SELECT toUnixTimestamp64Milli(timestamp) AS at_ms, "
			+ "toUnixTimestamp64Milli(received_at) AS received_ms, event_name FROM events "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", projectId.toString()))) {
			events.add(new ReplayEvent(record.getLong("at_ms"), record.getLong("received_ms"),
				roleOf(record.getString("event_name")), "", Map.of("server", "s1")));
		}
		events.sort(ReplayEvent.ORDER);
		SessionReplay replay = new SessionReplay(RULES, STREAM);
		replay.feed(events);
		return List.of(replay.finish(horizon()));
	}

	private static long horizon() {
		return BASE + (PAGE + 20L) * SECOND;
	}

	private static Role roleOf(String eventName) {
		return switch (eventName) {
			case "player.join" -> Role.JOIN;
			case "player.quit" -> Role.QUIT;
			default -> Role.HEARTBEAT;
		};
	}
}
