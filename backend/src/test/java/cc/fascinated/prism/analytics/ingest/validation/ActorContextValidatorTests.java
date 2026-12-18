package cc.fascinated.prism.analytics.ingest.validation;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.parse.IngestBatchParser;
import cc.fascinated.prism.analytics.ingest.parse.ParsedEvent;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.geo.CountryDatabase;
import cc.fascinated.prism.common.geo.CountryLookup;
import cc.fascinated.prism.common.geo.GeoProperties;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks the pack and actor-kind context rules against the committed Minecraft and generic packs, through the event
 * validator, so the codes the client sees are the ones tested.
 */
class ActorContextValidatorTests {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final IngestBatchParser PARSER = new IngestBatchParser(MAPPER);
	private static final IngestProperties PROPERTIES = new IngestProperties(500, 1_048_576, 64, 128, 1024, 128,
		Duration.ofDays(7), Duration.ofHours(1), 128, 16, 256, Duration.ofHours(1), 512, 1000, 20_000);
	private static final Set<String> SESSION_TOPOLOGY_IDS = Set.of("default", "minecraft");
	private static final PackRegistry PACKS = new PackRegistry(MAPPER, List.of("generic", "minecraft"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers", "minecraft_join_domains", "minecraft_vote_sites"));
	private static final GeoProperties GEO_OFF = new GeoProperties(false, Path.of("unused"), null, null);
	private static final EventValidator VALIDATOR = new EventValidator(PROPERTIES,
		new ActorContextValidator(PROPERTIES),
		new CountryLookup(GEO_OFF, new CountryDatabase(GEO_OFF, Clock.systemUTC())));
	private static final String PLAYER_UUID = "123e4567-e89b-42d3-a456-426614174000";
	private static final String SERVER_UUID = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";
	private static final String TRAIT_REVISION = "018f3c2a-7b8c-7d4e-9f10-0123456789cd";

	/**
	 * Minecraft events each paired with the outcome the validator must give: {@code accepted} or the rejection code.
	 *
	 * @return the event JSON and the expected outcome
	 */
	static Stream<Arguments> minecraftEventOutcomes() {
		return Stream.of(
			Arguments.of(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":300000"), "accepted"),
			Arguments.of(playerEvent("player.join", "backend", "\"rejoin_grace_ms\":300001"), "invalid_actor_context"),
			Arguments.of(playerEvent("player.heartbeat", "backend", "\"active_ms\":300000,\"window_ms\":300000"), "accepted"),
			Arguments.of(playerEvent("player.heartbeat", "backend", "\"active_ms\":5,\"window_ms\":4"), "invalid_activity_window"),
			Arguments.of(playerEvent("player.quit", "backend", "\"active_ms\":1,\"window_ms\":2,\"reason\":\"" + "r".repeat(64) + "\""), "accepted"),
			Arguments.of(playerEvent("player.quit", "backend", "\"active_ms\":1,\"window_ms\":2"), "invalid_actor_context"),
			Arguments.of(playerEvent("player.quit", "backend", "\"active_ms\":1,\"window_ms\":2,\"reason\":5"), "invalid_actor_context"),
			Arguments.of(playerEvent("player.quit", "backend", "\"active_ms\":1,\"window_ms\":2,\"reason\":\"x\",\"join_host\":\"example.com\""), "invalid_actor_context"),
			Arguments.of(playerEvent("player.join", "backend", "\"join_host\":\"example.com\""), "invalid_actor_context"),
			Arguments.of(playerEvent("player.join", "backend", "\"country\":\"DE\""), "invalid_actor_context"),
			Arguments.of(networkEvent("network.join", "direct", ""), "accepted"),
			Arguments.of(networkEvent("network.join", "backend", ""), "invalid_actor_context"),
			Arguments.of(networkEvent("network.join", "proxy", "\"platform\":\"java\""), "accepted"),
			Arguments.of(networkEvent("network.join", "proxy", "\"platform\":\"xbox\""), "invalid_actor_context"),
			Arguments.of(networkEvent("network.join", "proxy", "\"country\":\"DE\""), "invalid_actor_context"),
			Arguments.of(networkEvent("network.switch", "proxy", "\"from_server\":\"" + "b".repeat(65) + "\""), "invalid_actor_context"),
			Arguments.of(networkEvent("network.heartbeat", "direct", ""), "invalid_actor_context"),
			Arguments.of(rawPlayer(PLAYER_UUID, "Steve", null), "invalid_actor_context"),
			Arguments.of(playerEvent("prism.actor_traits", "backend", "\"trait_revision\":\"" + TRAIT_REVISION + "\""), "accepted"),
			Arguments.of(playerEvent("prism.actor_traits", "proxy", "\"trait_revision\":\"" + TRAIT_REVISION + "\""), "accepted"),
			Arguments.of(playerEvent("prism.actor_traits", "", "\"trait_revision\":\"" + TRAIT_REVISION + "\""), "invalid_actor_context"),
			Arguments.of(playerEvent("prism.actor_traits", "direct", "\"trait_revision\":\"" + TRAIT_REVISION + "\""), "invalid_actor_context"),
			Arguments.of(playerEvent("prism.actor_traits", "backend", "\"trait_revision\":\"" + PLAYER_UUID + "\""), "invalid_actor_context")
		);
	}

	@ParameterizedTest
	@MethodSource("minecraftEventOutcomes")
	void minecraftEventsAreAcceptedOrRefusedByTheirPackRules(String event, String expectedOutcome) throws Exception {
		assertThat(outcome(event, minecraftBatch())).isEqualTo(expectedOutcome);
	}

	@Test
	void readsStreamKeysFromThePresetInsteadOfFixedNames() throws Exception {
		ProjectPack minecraft = PACKS.require("minecraft");
		ActorRules rules = withStreamKeys(rulesByKind(minecraft).get("player"), new StreamKeys("target", null, 8,
			"grace_ms", 1000, new ActivityWindow("active_ms", "window_ms", 300_000)));
		ActorBatchContext batch = new ActorBatchContext(ApiKeyKind.SECRET, Map.of("player", rules),
			eventsByName(minecraft), minecraft.propertySchemas(), Optional.empty(), UUID.randomUUID(), Map.of(), Map.of(),
			new PackFieldSets(eventsByName(minecraft)));

		assertThat(outcome(playerEvent("player.join", "backend", "\"target\":\"lobby\",\"grace_ms\":1000"), batch))
			.isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.join", "backend", "\"to_server\":\"x\",\"rejoin_grace_ms\":999999"),
			batch)).isEqualTo("accepted");
		assertThat(outcome(playerEvent("player.join", "backend", "\"grace_ms\":1001"), batch))
			.isEqualTo("invalid_actor_context");
		assertThat(outcome(playerEvent("player.join", "backend", "\"target\":\"" + "t".repeat(9) + "\""), batch))
			.isEqualTo("invalid_actor_context");
	}

	@Test
	void acceptsProxyNetworkJoinAndNormalisesItsHost() throws Exception {
		ActorBatchContext batch = minecraftBatch();
		String join = networkEvent("network.join", "proxy", "\"join_host\":\"Play.Example.COM.\",\"platform\":\"bedrock\","
			+ "\"to_server\":\"lobby-1\",\"rejoin_grace_ms\":60000");
		ValidationResult result = VALIDATOR.validate(events(join), Instant.now(), Duration.ZERO,
			batch);

		assertThat(result.rejected()).isEmpty();
		assertThat(result.accepted().get(0).properties().get("join_host")).isEqualTo("play.example.com");
		assertThat(result.accepted().get(0).actorKind()).isEqualTo("player");
		assertThat(result.accepted().get(0).actorId()).isEqualTo(PLAYER_UUID);
	}

	/**
	 * A join host that is not a host name is dropped from the event, and the join is still accepted.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"1.2.3.4", "example..com", "user@example.com"})
	void dropsAMalformedJoinHostAndStillAcceptsTheJoin(String host) throws Exception {
		ValidationResult result = VALIDATOR.validate(
			events(networkEvent("network.join", "proxy", "\"join_host\":\"" + host + "\"")),
			Instant.now(), Duration.ZERO, minecraftBatch());

		assertThat(result.rejected()).isEmpty();
		assertThat(result.accepted().get(0).properties()).doesNotContainKey("join_host");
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
	private static List<ParsedEvent> events(String event) {
		return PARSER.parse(("{\"events\":[" + event + "]}").getBytes(StandardCharsets.UTF_8)).events();
	}

	private static String outcome(String event, ActorBatchContext batch) throws Exception {
		ValidationResult result = VALIDATOR.validate(events(event), Instant.now(), Duration.ZERO,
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
		return batchOf(PACKS.require("minecraft"));
	}

	private static ActorBatchContext genericBatch() {
		return batchOf(PACKS.require("generic"));
	}

	private static ActorBatchContext batchOf(ProjectPack pack) {
		return new ActorBatchContext(ApiKeyKind.SECRET, rulesByKind(pack), eventsByName(pack),
			pack.propertySchemas(), Optional.empty(), UUID.randomUUID(), Map.of(), Map.of(),
			new PackFieldSets(eventsByName(pack)));
	}

	/**
	 * Replaces the keys of every stream in a preset, so a test can show that the preset's keys decide what is read.
	 *
	 * @param rules the preset to copy
	 * @param keys the keys every stream carries
	 * @return the preset with the new keys
	 */
	private static ActorRules withStreamKeys(ActorRules rules, StreamKeys keys) {
		List<ActorRules.Stream> streams = rules.streams().stream().map((stream) -> new ActorRules.Stream(stream.id(), stream.movesPartition(),
			stream.layers(), stream.join(), stream.heartbeat(), stream.quit(), stream.switchEvent(),
			stream.graceSeconds(), keys)).toList();
		return new ActorRules(rules.version(), rules.kind(), rules.label(), rules.keyKinds(), rules.identity(),
			rules.required(), rules.partition(), rules.mode(), streams, rules.inactivitySeconds(), rules.activity(),
			rules.acquisition(), null);
	}

	private static Map<String, ActorRules> rulesByKind(ProjectPack pack) {
		return pack.presets().values().stream().collect(Collectors.toMap(ActorRules::kind, Function.identity()));
	}

	private static Map<String, EventDescriptor> eventsByName(ProjectPack pack) {
		return pack.events().stream().collect(Collectors.toMap(EventDescriptor::name, Function.identity()));
	}
}
