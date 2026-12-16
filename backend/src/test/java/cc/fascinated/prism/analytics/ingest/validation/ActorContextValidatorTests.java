package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the pack and actor-kind context rules against the committed Minecraft and generic packs, through the event
 * validator, so the codes the client sees are the ones tested.
 */
class ActorContextValidatorTests {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final IngestProperties PROPERTIES = new IngestProperties(500, 1_048_576, 64, 128, 1024, 128,
		Duration.ofDays(7), Duration.ofHours(1), 128, 16, 256, Duration.ofHours(1), 512, 1000, 20_000);
	private static final PackRegistry PACKS = new PackRegistry(MAPPER, PackRegistry.BUILT_IN_TYPES);
	private static final EventValidator VALIDATOR = new EventValidator(PROPERTIES,
		new ActorContextValidator(PROPERTIES));
	private static final String PLAYER_UUID = "123e4567-e89b-42d3-a456-426614174000";
	private static final String SERVER_UUID = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";
	private static final String TRAIT_REVISION = "018f3c2a-7b8c-7d4e-9f10-0123456789cd";

	@Test
	void acceptsBackendJoinWithGraceAtTheBounds() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":0"), batch)).isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":300000"), batch))
			.isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":300001"), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":-1"), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void requiresTheIdentityAndContextOfTheKind() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(rawPlayer(PLAYER_UUID, "Steve", null), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(rawPlayer(PLAYER_UUID, "   ", SERVER_UUID), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(rawPlayer(PLAYER_UUID, "Steve", PLAYER_UUID), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(rawPlayer(PLAYER_UUID.toUpperCase(), "Steve", SERVER_UUID), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(rawPlayer(PLAYER_UUID, "Steve", SERVER_UUID), batch)).isEqualTo("accepted");
	}

	@Test
	void checksBackendActivityWindowBounds() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(playerEvent("player.heartbeat", "backend", "\"active_ms\":0,\"window_ms\":0"), batch))
			.isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.heartbeat", "backend", "\"active_ms\":300000,\"window_ms\":300000"),
			batch)).isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.heartbeat", "backend", "\"active_ms\":5,\"window_ms\":4"), batch))
			.isEqualTo("invalid_activity_window");
		assertThat(outcome(playerEvent("player.heartbeat", "backend", "\"active_ms\":0,\"window_ms\":300001"), batch))
			.isEqualTo("invalid_activity_window");
		assertThat(outcome(playerEvent("player.heartbeat", "backend", "\"active_ms\":1.5,\"window_ms\":2"), batch))
			.isEqualTo("invalid_activity_window");
		assertThat(outcome(playerEvent("player.heartbeat", "backend", ""), batch)).isEqualTo("invalid_activity_window");
	}

	@Test
	void requiresAQuitReasonAndAWindowOnBackendQuits() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		String reason64 = "r".repeat(64);
		assertThat(outcome(playerEvent("player.quit", "backend",
			"\"active_ms\":1,\"window_ms\":2,\"reason\":\"" + reason64 + "\""), batch)).isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.quit", "backend", "\"active_ms\":1,\"window_ms\":2"), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("player.quit", "backend",
			"\"active_ms\":1,\"window_ms\":2,\"reason\":\"" + "r".repeat(65) + "\""), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void acceptsProxyNetworkJoinAndNormalisesItsHost() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		String join = networkEvent("network.join", "proxy", "\"join_host\":\"Play.Example.COM.\",\"platform\":\"bedrock\","
			+ "\"to_server\":\"lobby-1\",\"rejoin_grace_ms\":60000");
		ValidationResult result = VALIDATOR.validate(MAPPER.readTree("[" + join + "]"), Instant.now(), Duration.ZERO,
			batch);

		assertThat(result.rejected()).isEmpty();
		assertThat(result.accepted().get(0).properties().get("join_host")).isEqualTo("play.example.com");
		assertThat(result.accepted().get(0).actorKind()).isEqualTo("player");
		assertThat(result.accepted().get(0).actorId()).isEqualTo(PLAYER_UUID);
	}

	@Test
	void acceptsDirectAndProxyLayersOnlyOnNetworkJoin() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(networkEvent("network.join", "direct", ""), batch)).isEqualTo("accepted");
		assertThat(outcome(networkEvent("network.join", "backend", ""), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(networkEvent("network.join", "", ""), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(networkEvent("network.heartbeat", "direct", ""), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(networkEvent("network.heartbeat", "proxy", ""), batch)).isEqualTo("accepted");
	}

	@Test
	void refusesHostsThatAreNotDnsNames() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		for (String host : new String[] {"1.2.3.4", "example.com:25565", "a/b.example.com", "bad_name.example.com",
			"-leading.example.com", "example..com", "user@example.com"}) {
			assertThat(outcome(networkEvent("network.join", "proxy", "\"join_host\":\"" + host + "\""), batch))
				.as(host).isEqualTo("invalid_actor_context");
		}
	}

	@Test
	void refusesPlatformsOtherThanJavaAndBedrock() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(networkEvent("network.join", "proxy", "\"platform\":\"xbox\""), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(networkEvent("network.join", "proxy", "\"platform\":\"java\""), batch)).isEqualTo("accepted");
	}

	@Test
	void refusesFieldsOnEventsThatDoNotDeclareThem() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(playerEvent("player.join", "backend", "\"join_host\":\"example.com\""), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("player.join", "backend", "\"platform\":\"java\""), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void reservesCountryForServerEnrichment() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome(networkEvent("network.join", "proxy", "\"country\":\"DE\""), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("player.join", "backend", "\"country\":\"DE\""), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void acceptsNetworkSwitchAndQuitWithBackendNames() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		String name64 = "b".repeat(64);
		assertThat(outcome(networkEvent("network.switch", "proxy",
			"\"from_server\":\"" + name64 + "\",\"to_server\":\"lobby\""), batch)).isEqualTo("accepted");
		assertThat(outcome(networkEvent("network.switch", "proxy",
			"\"from_server\":\"" + "b".repeat(65) + "\""), batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(networkEvent("network.quit", "proxy", "\"from_server\":\"lobby\",\"reason\":\"disconnect\""),
			batch)).isEqualTo("accepted");
		assertThat(outcome(networkEvent("network.quit", "proxy", "\"from_server\":\"\",\"reason\":\"x\""), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void requiresAnAttributedTraitSnapshotWithAVersionSevenRevision() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		assertThat(outcome("{\"event_name\":\"prism.actor_traits\",\"properties\":{\"trait_revision\":\""
			+ TRAIT_REVISION + "\"}}", batch)).isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("prism.actor_traits", "backend",
			"\"trait_revision\":\"" + TRAIT_REVISION + "\""), batch)).isEqualTo("accepted");
		assertThat(outcome(playerEvent("prism.actor_traits", "backend",
			"\"trait_revision\":\"" + PLAYER_UUID + "\""), batch)).isEqualTo("invalid_actor_context");
	}

	@Test
	void leavesCustomEventsAndUnattributedEventsAlone() throws Exception {
		ActorBatchContext generic = genericBatch();
		assertThat(outcome("{\"event_name\":\"purchase\",\"properties\":{\"country\":\"DE\",\"join_host\":\"x\"}}",
			generic)).isEqualTo("accepted");
		assertThat(outcome("{\"event_name\":\"page_view\",\"actor_kind\":\"visitor\",\"actor_id\":\"v1\","
			+ "\"properties\":{\"visitor_id\":\"v1\",\"utm_source\":\"newsletter\"}}", generic)).isEqualTo("accepted");
		assertThat(outcome("{\"event_name\":\"web.interaction\",\"actor_kind\":\"visitor\",\"actor_id\":\"v1\","
			+ "\"properties\":{\"visitor_id\":\"v1\",\"utm_source\":\"newsletter\"}}", generic))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome("{\"event_name\":\"page_view\",\"actor_kind\":\"visitor\",\"actor_id\":\"v1\","
			+ "\"properties\":{\"utm_source\":\"newsletter\"}}", generic)).isEqualTo("invalid_actor_context");
		assertThat(outcome("{\"event_name\":\"page_view\",\"properties\":{\"country\":\"DE\"}}", generic))
			.isEqualTo("invalid_actor_context");
	}

	/**
	 * Runs one event through the validator and names the outcome: {@code accepted} or the rejection code.
	 *
	 * @param event the event object as JSON
	 * @param batch the batch context the event is checked in
	 * @return {@code accepted} or the wire code of the rejection
	 * @throws Exception when the event is not JSON
	 */
	private static String outcome(String event, ActorBatchContext batch) throws Exception {
		ValidationResult result = VALIDATOR.validate(MAPPER.readTree("[" + event + "]"), Instant.now(), Duration.ZERO,
			batch);
		return result.rejected().isEmpty() ? "accepted" : result.rejected().get(0).code();
	}

	private static String playerEvent(String name, String layer, String extraProperties) {
		return "{\"event_name\":\"" + name + "\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER_UUID
			+ "\",\"properties\":" + properties(layer, extraProperties) + "}";
	}

	private static String networkEvent(String name, String layer, String extraProperties) {
		return "{\"event_name\":\"" + name + "\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER_UUID
			+ "\",\"properties\":" + properties(layer, extraProperties) + "}";
	}

	/**
	 * A player.join-style event body with the identity and context a Minecraft event carries, so a test case only
	 * states what it changes. Its server is a UUIDv7 and its player id a canonical UUID.
	 *
	 * @param playerUuid the identity property
	 * @param playerName the player name
	 * @param server     the server id, or {@code null} to leave it out
	 * @return the event object as JSON
	 */
	private static String rawPlayer(String playerUuid, String playerName, String server) {
		String serverMember = server == null ? "" : ",\"server\":\"" + server + "\"";
		return "{\"event_name\":\"player.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER_UUID
			+ "\",\"properties\":{\"layer\":\"backend\",\"player_uuid\":\"" + playerUuid
			+ "\",\"player_name\":\"" + playerName + "\"" + serverMember + "}}";
	}

	/**
	 * The properties of a Minecraft event: the layer when one is given, the identity and required context, and the
	 * extra members of the test case.
	 *
	 * @param layer           the layer property, or empty to leave it out
	 * @param extraProperties comma-free extra members, or empty
	 * @return the properties object as JSON
	 */
	private static String properties(String layer, String extraProperties) {
		String layerMember = layer.isEmpty() ? "" : "\"layer\":\"" + layer + "\",";
		String extra = extraProperties.isEmpty() ? "" : "," + extraProperties;
		return "{" + layerMember + "\"player_uuid\":\"" + PLAYER_UUID + "\",\"player_name\":\"Steve\",\"server\":\""
			+ SERVER_UUID + "\"" + extra + "}";
	}

	private static ActorBatchContext minecraftBatch() {
		ProjectPack pack = PACKS.require("minecraft");
		return new ActorBatchContext(ApiKeyKind.SECRET, rulesByKind(pack), eventsByName(pack));
	}

	private static ActorBatchContext genericBatch() {
		ProjectPack pack = PACKS.require("generic");
		return new ActorBatchContext(ApiKeyKind.SECRET, rulesByKind(pack), eventsByName(pack));
	}

	private static Map<String, ActorRules> rulesByKind(ProjectPack pack) {
		return pack.presets().values().stream().collect(Collectors.toMap(ActorRules::kind, Function.identity()));
	}

	private static Map<String, EventDescriptor> eventsByName(ProjectPack pack) {
		return pack.events().stream().collect(Collectors.toMap(EventDescriptor::name, Function.identity()));
	}
}
