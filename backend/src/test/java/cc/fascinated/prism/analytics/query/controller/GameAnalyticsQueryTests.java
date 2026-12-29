package cc.fascinated.prism.analytics.query.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.TestActorEngine;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Every curated Minecraft page query, sent as the frontend sends it, against an empty and a populated Minecraft project.
 * The populated project holds two players over three days, the fixture from a midnight {@code DAY0}:
 * <pre>
 * day 0: p1 joins and quits on lobby, p2 joins and quits on survival
 * day 1: p1 joins and quits on survival
 * </pre>
 * Every test only reads, so the fixture is seeded once for the class instead of once per query.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GameAnalyticsQueryTests extends IntegrationTestBase {

	/**
	 * Midnight UTC thirty days ago: past the ingest lateness allowance, so the window's days are settled and not provisional.
	 */
	private static final Instant DAY0 = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(30, ChronoUnit.DAYS);
	private static final String FROM = DAY0.toString();
	private static final String TO = DAY0.plus(3, ChronoUnit.DAYS).toString();
	private static final String LOBBY = "0190d7c2-6b1e-7a3f-8c00-000000000001";
	private static final String SURVIVAL = "0190d7c2-6b1e-7a3f-8c00-000000000002";
	private static final String PLAYER_ONE = "5a1e0000-0000-4000-8000-000000000001";
	private static final String PLAYER_TWO = "5a1e0000-0000-4000-8000-000000000002";
	private static final Map<String, String> PLAYER_NAMES = Map.of(PLAYER_ONE, "player-one", PLAYER_TWO, "player-two");
	/** A full minute of activity, inside the preset's 300000 ms window cap. */
	private static final String ACTIVITY = "\"active_ms\":60000,\"window_ms\":60000";
	private static final String QUIT = "\"reason\":\"disconnect\",";

	@Autowired
	private ApplicationContext context;

	@Autowired
	private Client client;

	private Account owner;
	private UUID emptyProjectId;
	private UUID populatedProjectId;

	@BeforeAll
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		emptyProjectId = minecraftProject(orgId, "empty");
		populatedProjectId = minecraftProject(orgId, "populated");
		insertPlayerEvent("player.join", DAY0.plus(1, ChronoUnit.HOURS), PLAYER_ONE, LOBBY, "");
		insertPlayerEvent("player.heartbeat", DAY0.plus(90, ChronoUnit.MINUTES), PLAYER_ONE, LOBBY, ACTIVITY);
		insertPlayerEvent("player.quit", DAY0.plus(2, ChronoUnit.HOURS), PLAYER_ONE, LOBBY, QUIT + ACTIVITY);
		insertPlayerEvent("player.join", DAY0.plus(3, ChronoUnit.HOURS), PLAYER_TWO, SURVIVAL, "");
		insertPlayerEvent("player.quit", DAY0.plus(4, ChronoUnit.HOURS), PLAYER_TWO, SURVIVAL, QUIT + ACTIVITY);
		insertPlayerEvent("player.join", DAY0.plus(25, ChronoUnit.HOURS), PLAYER_ONE, SURVIVAL, "");
		insertPlayerEvent("player.quit", DAY0.plus(26, ChronoUnit.HOURS), PLAYER_ONE, SURVIVAL, QUIT + ACTIVITY);
		new TestActorEngine(context, Instant.now()).publish(populatedProjectId);
	}

	private UUID minecraftProject(UUID orgId, String slug) throws Exception {
		return ProjectFixtures.createProject(owner, orgId, slug, slug, null, MinecraftProjects.TYPE);
	}

	/**
	 * Writes one player event straight into ClickHouse, past the ingest's timestamp window, so the days of the
	 * window are settled when the actors are built. Carries the properties the Paper plugin sends.
	 *
	 * @param name the event name
	 * @param at the event time
	 * @param player the player's UUID, which is also the actor ID
	 * @param server the server the event came from
	 * @param extraProperties further properties without a trailing comma, or empty
	 */
	private void insertPlayerEvent(String name, Instant at, String player, String server, String extraProperties) {
		String properties = "\"server\":\"" + server + "\",\"layer\":\"backend\",\"player_uuid\":\"" + player
			+ "\",\"player_name\":\"" + PLAYER_NAMES.get(player) + "\"" + (extraProperties.isEmpty() ? "" : "," + extraProperties);
		ActorFixtures.insertEvent(client, populatedProjectId, MinecraftProjects.PLAYER_KIND, name, player,
			at.toEpochMilli(), at.toEpochMilli(), "{" + properties + "}");
	}

	/**
	 * The request body of a page query over the fixture window.
	 *
	 * @param fields the query fields after the range, each followed by a comma, or empty
	 * @return the JSON body
	 */
	private static String page(String fields) {
		return "{\"from\":\"" + FROM + "\",\"to\":\"" + TO + "\",\"source\":\"actors\",\"actor_kind\":\""
			+ MinecraftProjects.PLAYER_KIND + "\"," + fields + "}";
	}

	/**
	 * The curated page queries as the frontend issues them (`frontend/src/lib/queries`), with the range already resolved.
	 *
	 * @return one named query per page card
	 */
	static Stream<Arguments> pageQueries() {
		return Stream.of(
			Arguments.of("network presence series", page("\"presence\":{\"measure\":\"presence_series\"},\"interval\":\"auto\"")),
			Arguments.of("network retained reach", page("\"presence\":{\"measure\":\"retained_reach\"}")),
			Arguments.of("network first observed", page("\"presence\":{\"measure\":\"first_observed_count\"}")),
			Arguments.of("network acquisition by join domain", page("\"presence\":{\"measure\":\"acquisition_breakdown\","
				+ "\"membership\":\"window\",\"limit\":10},\"acquisition_dimension\":\"join_host\"")),
			Arguments.of("servers presence per server", page("\"presence\":{\"measure\":\"presence_series\","
				+ "\"group_by\":\"server\"},\"interval\":\"auto\"")),
			Arguments.of("players daily actives", page("\"metrics\":[{\"key\":\"dau\",\"aggregation\":\"dau\"},"
				+ "{\"key\":\"wau\",\"aggregation\":\"wau\"},{\"key\":\"mau\",\"aggregation\":\"mau\"},"
				+ "{\"key\":\"stickiness\",\"aggregation\":\"stickiness\"}],\"interval\":\"1d\"")),
			Arguments.of("players daily playtime", page("\"metrics\":[{\"key\":\"connected_ms\",\"aggregation\":\"connected_ms\"},"
				+ "{\"key\":\"active_ms\",\"aggregation\":\"active_ms\"}],\"interval\":\"1d\"")),
			Arguments.of("players session totals", page("\"metrics\":[{\"key\":\"sessions\",\"aggregation\":\"sessions\"},"
				+ "{\"key\":\"sessions_per_actor\",\"aggregation\":\"sessions_per_actor\"},"
				+ "{\"key\":\"avg_session_ms\",\"aggregation\":\"avg_session_ms\"},"
				+ "{\"key\":\"median_session_ms\",\"aggregation\":\"median_session_ms\"}]")),
			Arguments.of("players cohort by join domain", page("\"metrics\":[{\"key\":\"cohort_size\",\"aggregation\":\"cohort_size\"},"
				+ "{\"key\":\"retained_actors\",\"aggregation\":\"retained_actors\"},"
				+ "{\"key\":\"retention\",\"aggregation\":\"retention\"}],\"horizon_days\":[7],"
				+ "\"acquisition_dimension\":\"join_host\"")),
			Arguments.of("players average return interval", page("\"aggregation\":\"average_return_interval\"")),
			Arguments.of("retention exact by day", page("\"aggregation\":\"retention_curve\",\"cohort_matrix\":{\"period\":\"day\","
				+ "\"variant\":\"exact\",\"horizon_days\":7,\"minimum_cohort\":20}")),
			Arguments.of("retention split by platform", page("\"aggregation\":\"retention_curve\",\"cohort_matrix\":{\"period\":\"day\","
				+ "\"variant\":\"rolling\",\"horizon_days\":7,\"minimum_cohort\":20,\"split\":\"platform\"}")),
			Arguments.of("domains trend", page("\"metrics\":[{\"key\":\"new_players\",\"aggregation\":\"cohort_size\"}],"
				+ "\"horizon_days\":[7],\"acquisition_dimension\":\"join_host\",\"interval\":\"1d\"")),
			Arguments.of("domains table", page("\"metrics\":[{\"key\":\"eligible\",\"aggregation\":\"cohort_size\"},"
				+ "{\"key\":\"returned\",\"aggregation\":\"retained_actors\"},"
				+ "{\"key\":\"retention\",\"aggregation\":\"retention\"}],\"horizon_days\":[7],"
				+ "\"acquisition_dimension\":\"join_host\"")),
			Arguments.of("servers gauge latest per server", "{\"from\":\"" + FROM + "\",\"to\":\"" + TO
				+ "\",\"source\":\"metrics\",\"metric\":\"minecraft.tps\",\"group_by\":[\"server\"],"
				+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"latest\"}]}"),
			Arguments.of("servers gauge series", "{\"from\":\"" + FROM + "\",\"to\":\"" + TO
				+ "\",\"source\":\"metrics\",\"metric\":\"minecraft.tps\",\"group_by\":[\"server\"],"
				+ "\"aggregation\":\"avg\",\"interval\":\"auto\"}"),
			Arguments.of("server detail gauge table", "{\"from\":\"" + FROM + "\",\"to\":\"" + TO
				+ "\",\"source\":\"metrics\",\"metric\":\"minecraft.heap_used_bytes\",\"group_by\":[\"server\"],"
				+ "\"metrics\":[{\"key\":\"value\",\"aggregation\":\"avg\"}]" + lobbyFilter() + "}"),
			Arguments.of("server detail event count", "{\"from\":\"" + FROM + "\",\"to\":\"" + TO
				+ "\",\"source\":\"events\",\"event_name\":\"player.join\",\"metrics\":[{\"key\":\"value\","
				+ "\"aggregation\":\"count\"}]" + lobbyFilter() + "}"),
			Arguments.of("server detail players by day", page("\"metrics\":[{\"key\":\"dau\",\"aggregation\":\"dau\"}],"
				+ "\"interval\":\"1d\"" + lobbyFilter())),
			Arguments.of("server detail daily disk change", "{\"from\":\"" + FROM + "\",\"to\":\"" + TO
				+ "\",\"source\":\"metrics\",\"metric\":\"minecraft.world_size_bytes\",\"aggregation\":\"latest\","
				+ "\"interval\":\"1d\",\"difference\":true,\"group_by\":[\"world\"]" + lobbyFilter() + "}"));
	}

	/**
	 * The server filter of a lobby-scoped page: the fragment that keeps only the lobby's visits.
	 *
	 * @return the filter field, starting with a comma
	 */
	private static String lobbyFilter() {
		return ",\"filters\":[{\"property\":\"server\",\"op\":\"eq\",\"value\":\"" + LOBBY + "\"}]";
	}

	@ParameterizedTest(name = "{0} answers on an empty project")
	@MethodSource("pageQueries")
	void everyPageQueryAnswersOnAnEmptyProject(String name, String body) throws Exception {
		run(emptyProjectId, body);
	}

	@ParameterizedTest(name = "{0} answers on a populated project")
	@MethodSource("pageQueries")
	void everyPageQueryAnswersOnAPopulatedProject(String name, String body) throws Exception {
		run(populatedProjectId, body);
	}

	/**
	 * Sends a query to a project, asserting the status first.
	 *
	 * @param projectId the project the query reads
	 * @param body the request body
	 */
	private void run(UUID projectId, String body) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", body);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
	}
}
