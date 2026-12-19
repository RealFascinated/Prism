package cc.fascinated.prism.analytics.pack;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.analytics.pack.service.EventPropertySchemas;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.pack.service.PackValidator;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PackRegistryTests {

	private static final Set<String> SESSION_TOPOLOGY_IDS = Set.of("default", "minecraft");

	private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

	private static final String VALID_MINECRAFT_PRESET = """
		{"version": 1, "kind": "player", "label": "Player", "keyKinds": ["SECRET"],
		 "identity": {"field": "player_uuid", "format": "CANONICAL_UUID"},
		 "required": {"player_name": "TEXT", "server": "UUIDV7"}, "partition": "server",
		 "mode": "LIFECYCLE",
		 "streams": [{"id": "backend", "movesPartition": false, "layers": ["backend"],
		   "join": "player.join", "heartbeat": "player.heartbeat",
		   "quit": "player.quit", "switchEvent": null, "graceSeconds": 60,
		   "keys": {"partitionTo": "to_server", "partitionFrom": "from_server", "maxNameLength": 64,
		     "grace": "rejoin_grace_ms", "maxGraceMillis": 300000,
		     "activity": {"activeKey": "active_ms", "windowKey": "window_ms", "maxWindowMillis": 300000}}}],
		 "inactivitySeconds": null, "activity": ["player.join", "player.heartbeat"],
		 "acquisition": [{"key": "join_host", "format": "DNS", "maxLength": 253}]}""";

	private static final String VALID_NETWORK_STREAM = """
		{"id": "network", "movesPartition": true, "layers": ["proxy", "direct"],
		 "join": "network.join", "heartbeat": "network.heartbeat",
		 "quit": "network.quit", "switchEvent": "network.switch", "graceSeconds": 60,
		 "keys": {"partitionTo": "to_server", "partitionFrom": "from_server", "maxNameLength": 64,
		   "grace": "rejoin_grace_ms", "maxGraceMillis": 300000, "activity": null}}""";

	@Test
	void loadsShippedPacks() throws Exception {
		PackRegistry registry = new PackRegistry(OBJECT_MAPPER, List.of("generic", "minecraft", "synthetic"),
			SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers", "minecraft_join_domains", "minecraft_vote_sites"));

		assertThat(registry.list()).extracting(ProjectPack::type).containsExactly("generic", "minecraft", "synthetic");
		assertThat(registry.require("generic").presets()).containsOnlyKeys("generic", "web");
		assertThat(registry.require("generic").presets().get("generic").kind()).isEqualTo(ActorKindNames.GENERIC);
		assertThat(registry.require("generic").pages()).isEmpty();
		assertThat(registry.require("minecraft").presets().get("minecraft").mode())
			.isEqualTo(ActorRules.Mode.LIFECYCLE);
		PackValidator.validate(withPages(minecraftPack(), List.of("server-detail")));

		ProjectPack synthetic = registry.require("synthetic");
		assertThat(synthetic.label()).isEqualTo("Synthetic");
		assertThat(synthetic.presets().get("synthetic").kind()).isEqualTo("probe");
		assertThat(synthetic.events()).extracting(EventDescriptor::name).containsExactly("probe.ping");
		assertThat(synthetic.layerNames()).containsOnlyKeys("backend");
	}

	@Test
	void rejectsMalformedRules() throws Exception {
		ProjectPack minecraft = minecraftPack();
		PackValidator.validate(withPreset(minecraft, VALID_MINECRAFT_PRESET));

		String[][] replacements = {
			{"\"activity\": [\"player.join\", \"player.heartbeat\"]", "\"activity\": [\"player.nope\"]"},
			{"\"maxLength\": 253", "\"maxLength\": 300"},
			{"\"partition\": \"server\"", "\"partition\": \"world\""},
			{"\"kind\": \"player\"", "\"kind\": \"Player\""},
			{"\"mode\": \"LIFECYCLE\"", "\"mode\": \"NONE\""},
			{"\"version\": 1,", "\"version\": 1, \"extra\": true,"},
			{"\"maxNameLength\": 64", "\"maxNameLength\": 0"},
			{"\"maxWindowMillis\": 300000", "\"maxWindowMillis\": 86400001"},
		};
		for (String[] replacement : replacements) {
			String preset = VALID_MINECRAFT_PRESET.replace(replacement[0], replacement[1]);
			assertThat(preset).as("replacement applied: %s", replacement[0]).isNotEqualTo(VALID_MINECRAFT_PRESET);
			assertThatThrownBy(() -> PackValidator.validate(withPreset(minecraft, preset)))
				.as("preset with %s", replacement[1])
				.isInstanceOf(Exception.class);
		}
	}

	/**
	 * Pack-level rules that each reject a pack with a message naming the broken part.
	 *
	 * @return the check that must throw, and a fragment of the message it must throw
	 */
	static Stream<Arguments> invalidPacks() {
		ProjectPack minecraft = minecraftPack();
		String networkNotMovingPartitions = VALID_NETWORK_STREAM.replace("\"movesPartition\": true", "\"movesPartition\": false");
		String networkOnBackend = VALID_NETWORK_STREAM.replace("\"layers\": [\"proxy\", \"direct\"]", "\"layers\": [\"backend\"]");
		List<EventDescriptor> duplicated = new ArrayList<>(minecraft.events());
		duplicated.add(minecraft.events().get(0));
		List<EventDescriptor> mislayered = new ArrayList<>(minecraft.events());
		mislayered.add(new EventDescriptor("network.bogus", "Bogus", List.of("backend"), false, List.of(), List.of(),
			List.of(), null));
		List<EventDescriptor> unknownLayer = new ArrayList<>(minecraft.events());
		unknownLayer.add(new EventDescriptor("network.ghost", "Ghost", List.of("ghost"), false, List.of(), List.of(),
			List.of(), null));
		return Stream.of(
			rejected(() -> PackValidator.validate(withPreset(minecraft, presetWithStream(networkNotMovingPartitions))),
				"movesPartition"),
			rejected(() -> PackValidator.validate(withPreset(minecraft, presetWithStream(networkOnBackend))),
				"is not reported by the layer of the network stream"),
			rejected(() -> PackValidator.validate(withPages(minecraft, List.of("nope"))), "not registered by the pack"),
			rejected(() -> PackValidator.validate(new ProjectPack(minecraft.type(), minecraft.label(), List.of("Server Detail"),
				List.of(), minecraft.presets(), minecraft.layerNames(), minecraft.events(), minecraft.metrics(),
				minecraft.propertySchemas(), minecraft.sessionTopology(), List.of(), List.of())), "page id"),
			rejected(() -> PackValidator.validate(withEvents(minecraft, duplicated)), "declared twice"),
			rejected(() -> PackValidator.validate(withEvents(minecraft, mislayered)), "may not report"),
			rejected(() -> PackValidator.validate(withEvents(minecraft, unknownLayer)), "may not report"),
			rejected(() -> PackValidator.validate(withNetworkJoin(minecraft, (event) -> new EventDescriptor(event.name(),
				event.label(), event.layers(), event.firstActivity(), event.fields(), List.of("country", "country"),
				List.of(), event.schema()))), "enriched key country"),
			rejected(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
				List.of(new EventField("platform", ValueFormat.ENUM, null)))), "needs a values list"),
			rejected(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
				List.of(new EventField("platform", ValueFormat.ENUM, List.of("java", "java"))))), "lists value java twice"),
			rejected(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
				List.of(new EventField("platform", ValueFormat.TEXT, List.of("java"))))), "only allowed with format ENUM")
		);
	}

	@ParameterizedTest
	@MethodSource("invalidPacks")
	void rejectsInvalidPacks(ThrowingCallable check, String expectedMessage) {
		assertThatThrownBy(check).hasMessageContaining(expectedMessage);
	}

	@Test
	void rejectsMalformedPropertySchemasAtLoad() throws Exception {
		List<EventDescriptor> notAnObject = List.of(new EventDescriptor("probe.ping", "Ping", List.of("backend"), false,
			List.of(), List.of(), List.of(), OBJECT_MAPPER.readTree("[]")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(notAnObject)).hasMessageContaining("JSON object");

		List<EventDescriptor> badKeyword = List.of(new EventDescriptor("probe.ping", "Ping", List.of("backend"), false,
			List.of(), List.of(), List.of(), OBJECT_MAPPER.readTree("{\"type\": 5}")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(badKeyword)).hasMessageContaining("probe.ping");
	}

	private static Arguments rejected(ThrowingCallable check, String expectedMessage) {
		return Arguments.of(check, expectedMessage);
	}

	private static String presetWithStream(String stream) {
		return VALID_MINECRAFT_PRESET.replace("}],\n \"inactivitySeconds\"", "},\n" + stream + "],\n \"inactivitySeconds\"");
	}

	private static ProjectPack withEvents(ProjectPack pack, List<EventDescriptor> events) {
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pack.pages(), pack.presets(), pack.layerNames(),
			events, pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of(), List.of());
	}

	private static ProjectPack withNetworkJoin(ProjectPack pack, UnaryOperator<EventDescriptor> change) {
		return withEvents(pack, pack.events().stream()
			.map((event) -> event.name().equals("network.join") ? change.apply(event) : event).toList());
	}

	private static ProjectPack withNetworkJoinFields(ProjectPack pack, List<EventField> fields) {
		return withNetworkJoin(pack, (event) -> new EventDescriptor(event.name(), event.label(), event.layers(),
			event.firstActivity(), fields, event.enriched(), List.of(), event.schema()));
	}

	private static ProjectPack minecraftPack() {
		return new PackRegistry(OBJECT_MAPPER, List.of("minecraft"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers", "minecraft_join_domains", "minecraft_vote_sites"))
			.require("minecraft");
	}

	private static ProjectPack withPreset(ProjectPack pack, String presetJson) throws Exception {
		ActorRules rules = OBJECT_MAPPER.readValue(presetJson, ActorRules.class);
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pack.pages(), Map.of("minecraft", rules),
			pack.layerNames(), pack.events(), pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of(), List.of());
	}

	private static ProjectPack withPages(ProjectPack pack, List<String> pages) {
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pages, pack.presets(), pack.layerNames(),
			pack.events(), pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of(), List.of());
	}
}
