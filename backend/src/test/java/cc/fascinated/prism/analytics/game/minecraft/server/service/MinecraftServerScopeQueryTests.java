package cc.fascinated.prism.analytics.game.minecraft.server.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MinecraftServerScopeQueryTests extends IntegrationTestBase {

	private static final String PLAYER_ROUTED_TO_ALPHA = "0b5e7a10-0000-4000-8000-000000000001";
	private static final String PLAYER_JOINED_ALPHA_DIRECTLY = "0b5e7a10-0000-4000-8000-000000000002";
	private static final String PLAYER_ALPHA_BOTH_WAYS = "0b5e7a10-0000-4000-8000-000000000005";
	private static final String PLAYER_ROUTED_TO_UNLINKED = "0b5e7a10-0000-4000-8000-000000000003";
	private static final String PLAYER_ROUTED_TO_AMBIGUOUS = "0b5e7a10-0000-4000-8000-000000000004";

	private static final UUID PROXY_ONE = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-000000000001");
	private static final UUID PROXY_TWO = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-000000000002");
	private static final UUID ALPHA = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-000000000011");
	private static final UUID DUP_ON_PROXY_ONE = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-000000000012");
	private static final UUID DUP_ON_PROXY_TWO = UUID.fromString("018f3c2a-7b8c-7d4e-9f10-000000000013");

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	void serverScopeCountsEachPlayerOnceAcrossDirectAndProxiedJoins() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner);
		String key = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		register(key, PROXY_ONE, "{\"name\":\"proxy-one\",\"software\":\"velocity\",\"plugin_version\":\"1.0.0\"}");
		register(key, PROXY_TWO, "{\"name\":\"proxy-two\",\"software\":\"velocity\",\"plugin_version\":\"1.0.0\"}");
		register(key, ALPHA, backend("alpha", PROXY_ONE, "alpha"));
		register(key, DUP_ON_PROXY_ONE, backend("dup-one", PROXY_ONE, "dup"));
		register(key, DUP_ON_PROXY_TWO, backend("dup-two", PROXY_TWO, "dup"));

		EventFixtures.ingest(port, jdbcTemplate, projectId,
			join(PLAYER_ROUTED_TO_ALPHA, "proxy", PROXY_ONE, "alpha"),
			join(PLAYER_JOINED_ALPHA_DIRECTLY, "direct", ALPHA, null),
			join(PLAYER_ALPHA_BOTH_WAYS, "direct", ALPHA, null),
			join(PLAYER_ALPHA_BOTH_WAYS, "proxy", PROXY_ONE, "alpha"),
			join(PLAYER_ROUTED_TO_UNLINKED, "proxy", PROXY_ONE, "gamma"),
			join(PLAYER_ROUTED_TO_AMBIGUOUS, "proxy", PROXY_ONE, "dup"));

		String query = "{\"source\":\"events\",\"event_name\":\"network.join\","
			+ "\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"}],"
			+ "\"from\":\"" + Instant.now().minus(1, ChronoUnit.DAYS) + "\",\"to\":\"" + Instant.now().plus(1, ChronoUnit.DAYS)
			+ "\",\"server_scope\":\"" + ALPHA + "\"}";
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", query);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body().get("rows").get(0).get(0).asDouble()).isEqualTo(3.0);
	}

	@ParameterizedTest
	@ValueSource(strings = {"not-a-server-id", "018f3c2a-7b8c-7d4e-9f10-0000000000ff"})
	void serverScopeRejectsValuesThatAreNotServersOfTheProject(String serverScope) throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner);
		String query = "{\"source\":\"actors\",\"actor_kind\":\"player\","
			+ "\"metrics\":[{\"key\":\"dau\",\"aggregation\":\"dau\"}],\"interval\":\"1d\","
			+ "\"from\":\"" + Instant.now().minus(1, ChronoUnit.DAYS) + "\",\"to\":\"" + Instant.now() + "\","
			+ "\"server_scope\":\"" + serverScope + "\"}";
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", query);

		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("code").asString()).isEqualTo("invalid_query");
	}

	private UUID minecraftProject(Account owner) throws Exception {
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"network\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		return UUID.fromString(created.body().get("id").asString());
	}

	private void register(String key, UUID serverId, String body) throws Exception {
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + serverId + "/registration", body);
		assertThat(registered.status()).isEqualTo(200);
	}

	private static String backend(String name, UUID proxyId, String proxyBackend) {
		return "{\"name\":\"" + name + "\",\"software\":\"paper\",\"plugin_version\":\"1.0.0\","
			+ "\"game_version\":\"1.21.4\",\"proxy\":{\"id\":\"" + proxyId + "\",\"backend\":\"" + proxyBackend + "\"}}";
	}

	/**
	 * A network.join as a proxy or backend reports it. A proxied join names the backend the player was routed to, and a
	 * direct join leaves it out.
	 */
	private static String join(String playerId, String layer, UUID serverId, String toServer) {
		String toServerField = toServer == null ? "" : ",\"to_server\":\"" + toServer + "\"";
		return "{\"event_name\":\"network.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + playerId
			+ "\",\"properties\":{\"player_uuid\":\"" + playerId + "\",\"player_name\":\"Steve\",\"layer\":\"" + layer
			+ "\",\"server\":\"" + serverId + "\",\"platform\":\"java\"" + toServerField + "}}";
	}
}
