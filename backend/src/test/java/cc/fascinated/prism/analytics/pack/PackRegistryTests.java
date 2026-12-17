package cc.fascinated.prism.analytics.pack;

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
import cc.fascinated.prism.common.exception.ApiException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PackRegistryTests {

	private static final Set<String> SESSION_TOPOLOGY_IDS = Set.of("default", "minecraft");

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

	private final ObjectMapper objectMapper = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

	@Test
	void loadsListedTypesWithTheirPresets() {
		PackRegistry registry = new PackRegistry(objectMapper, List.of("generic", "minecraft"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers"));

		assertThat(registry.list()).extracting(ProjectPack::type).containsExactly("generic", "minecraft");
		assertThat(registry.require("generic").presets()).containsOnlyKeys("generic", "web");
		assertThat(registry.require("generic").pages()).isEmpty();
		assertThat(registry.require("minecraft").presets().get("minecraft").mode())
			.isEqualTo(ActorRules.Mode.LIFECYCLE);
	}

	@Test
	void discoversBuiltInTypesFromTheClasspathInAlphabeticalOrder() {
		List<String> types = PackRegistry.builtInTypes();

		assertThat(types).contains("generic", "minecraft");
		assertThat(types).isSorted();
	}

	@Test
	void unknownTypeIsRejectedWithoutDefault() {
		PackRegistry registry = new PackRegistry(objectMapper, List.of("generic", "minecraft"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers"));

		assertThatThrownBy(() -> registry.require("nope")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> registry.require(null)).isInstanceOf(ApiException.class);
	}

	@Test
	void syntheticThirdPackLoadsWithoutCodeChanges() {
		PackRegistry registry = new PackRegistry(objectMapper, List.of("generic", "minecraft", "synthetic"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers"));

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
			{"\"activity\": [\"player.join\", \"player.heartbeat\"]", "\"activity\": [\"prism.actor_traits\"]"},
			{"\"maxLength\": 253", "\"maxLength\": 300"},
			{"\"key\": \"join_host\", \"format\": \"DNS\"", "\"key\": \"utm_source\", \"format\": \"PRINTABLE\""},
			{"\"partition\": \"server\"", "\"partition\": \"world\""},
			{"\"kind\": \"player\"", "\"kind\": \"Player\""},
			{"\"mode\": \"LIFECYCLE\"", "\"mode\": \"NONE\""},
			{"\"version\": 1,", "\"version\": 1, \"extra\": true,"},
			{"\"switchEvent\": null", "\"switchEvent\": \"player.join\""},
			{"\"keys\": {", "\"keys\": null, \"unused\": {"},
			{"\"maxNameLength\": 64", "\"maxNameLength\": 0"},
			{"\"maxGraceMillis\": 300000", "\"maxGraceMillis\": -1"},
			{"\"partitionTo\": \"to_server\"", "\"partitionTo\": \"not a key\""},
			{"\"maxWindowMillis\": 300000", "\"maxWindowMillis\": 86400001"},
			{"\"layers\": [\"backend\"]", "\"layers\": [\"proxy\"]"},
			{"\"layers\": [\"backend\"]", "\"layers\": []"},
			{"\"id\": \"backend\"", "\"id\": \"Backend Lane\""},
		};
		for (String[] replacement : replacements) {
			String preset = VALID_MINECRAFT_PRESET.replace(replacement[0], replacement[1]);
			assertThat(preset).as("replacement applied: %s", replacement[0]).isNotEqualTo(VALID_MINECRAFT_PRESET);
			assertThatThrownBy(() -> PackValidator.validate(withPreset(minecraft, preset)))
				.as("preset with %s", replacement[1])
				.isInstanceOf(Exception.class);
		}
	}

	@Test
	void acceptsStreamNamesAndFlagsDeclaredByThePack() throws Exception {
		ProjectPack minecraft = minecraftPack();
		String renamedStream = VALID_MINECRAFT_PRESET.replace("\"id\": \"backend\"", "\"id\": \"lane_one\"");
		PackValidator.validate(withPreset(minecraft, renamedStream));

		String twoStreams = VALID_MINECRAFT_PRESET.replace("}],\n \"inactivitySeconds\"",
			"},\n" + VALID_NETWORK_STREAM + "],\n \"inactivitySeconds\"");
		assertThat(twoStreams).isNotEqualTo(VALID_MINECRAFT_PRESET);
		PackValidator.validate(withPreset(minecraft, twoStreams));
	}

	@Test
	void rejectsSwitchEventOnAStreamThatDoesNotMovePartitions() throws Exception {
		ProjectPack minecraft = minecraftPack();
		String network = VALID_NETWORK_STREAM.replace("\"movesPartition\": true", "\"movesPartition\": false");
		String preset = VALID_MINECRAFT_PRESET.replace("}],\n \"inactivitySeconds\"", "},\n" + network + "],\n \"inactivitySeconds\"");

		assertThatThrownBy(() -> PackValidator.validate(withPreset(minecraft, preset)))
			.hasMessageContaining("movesPartition");
	}

	@Test
	void rejectsStreamEventsFromLayersTheStreamDoesNotRead() throws Exception {
		ProjectPack minecraft = minecraftPack();
		String networkOnBackend = VALID_NETWORK_STREAM.replace("\"layers\": [\"proxy\", \"direct\"]", "\"layers\": [\"backend\"]");
		String preset = VALID_MINECRAFT_PRESET.replace("}],\n \"inactivitySeconds\"", "},\n" + networkOnBackend + "],\n \"inactivitySeconds\"");

		assertThatThrownBy(() -> PackValidator.validate(withPreset(minecraft, preset)))
			.hasMessageContaining("is not reported by the layer of the network stream");
	}

	@Test
	void rejectsDuplicateCatalogueEntries() throws Exception {
		ProjectPack minecraft = minecraftPack();
		List<EventDescriptor> duplicated = new ArrayList<>(minecraft.events());
		duplicated.add(minecraft.events().get(0));
		ProjectPack pack = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pageIds(), minecraft.pages(),
			minecraft.presets(), minecraft.layerNames(), duplicated, minecraft.metrics(), minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());

		assertThatThrownBy(() -> PackValidator.validate(pack)).hasMessageContaining("declared twice");
	}

	@Test
	void acceptsPagesTheTypeRegistersAndRejectsOthers() throws Exception {
		ProjectPack minecraft = minecraftPack();
		assertThat(minecraft.pageIds()).contains("server-detail", "network");

		ProjectPack registeredPage = withPages(minecraft, List.of("server-detail"));
		PackValidator.validate(registeredPage);

		ProjectPack unknownPage = withPages(minecraft, List.of("nope"));
		assertThatThrownBy(() -> PackValidator.validate(unknownPage)).hasMessageContaining("not registered by the pack");
	}

	@Test
	void rejectsPageIdsThatAreNotLowerCaseSlugs() throws Exception {
		ProjectPack minecraft = minecraftPack();
		ProjectPack badPageId = new ProjectPack(minecraft.type(), minecraft.label(), List.of("Server Detail"),
			List.of(), minecraft.presets(), minecraft.layerNames(), minecraft.events(), minecraft.metrics(),
			minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());

		assertThatThrownBy(() -> PackValidator.validate(badPageId)).hasMessageContaining("page id");
	}

	@Test
	void acceptsFreeLayerNamesDeclaredByThePack() throws Exception {
		ProjectPack minecraft = minecraftPack();
		Map<String, List<String>> layerNames = new LinkedHashMap<>(minecraft.layerNames());
		layerNames.put("kiosk", List.of("kiosk."));
		List<EventDescriptor> events = new ArrayList<>(minecraft.events());
		events.add(new EventDescriptor("kiosk.tap", "Tap", List.of("kiosk"), false, List.of(), List.of(), List.of(), null));
		ProjectPack pack = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pageIds(), minecraft.pages(),
			minecraft.presets(), layerNames, events, minecraft.metrics(), minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());

		PackValidator.validate(pack);
	}

	@Test
	void rejectsEventsFromLayersThePackDoesNotDeclare() throws Exception {
		ProjectPack minecraft = minecraftPack();
		List<EventDescriptor> mislayered = new ArrayList<>(minecraft.events());
		mislayered.add(new EventDescriptor("network.bogus", "Bogus", List.of("backend"), false, List.of(), List.of(),
			List.of(), null));
		ProjectPack wrongLayer = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pageIds(),
			minecraft.pages(), minecraft.presets(), minecraft.layerNames(), mislayered, minecraft.metrics(),
			minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());

		assertThatThrownBy(() -> PackValidator.validate(wrongLayer)).hasMessageContaining("may not report");

		List<EventDescriptor> unknownLayer = new ArrayList<>(minecraft.events());
		unknownLayer.add(new EventDescriptor("network.ghost", "Ghost", List.of("ghost"), false, List.of(), List.of(),
			List.of(), null));
		ProjectPack ghostLayer = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pageIds(),
			minecraft.pages(), minecraft.presets(), minecraft.layerNames(), unknownLayer, minecraft.metrics(),
			minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());
		assertThatThrownBy(() -> PackValidator.validate(ghostLayer)).hasMessageContaining("may not report");
	}

	@Test
	void readsEnrichedKeysFromEachEventInThePack() throws Exception {
		ProjectPack minecraft = minecraftPack();
		EventDescriptor networkJoin = minecraft.events().stream()
			.filter((event) -> event.name().equals("network.join")).findFirst().orElseThrow();
		assertThat(networkJoin.enriched()).containsExactly("country");
		assertThat(networkJoin.firstActivity()).isTrue();

		List<EventDescriptor> events = minecraft.events().stream().map((event) -> event.name().equals("network.join")
			? new EventDescriptor(event.name(), event.label(), event.layers(), event.firstActivity(), event.fields(),
				List.of("country", "country"), List.of(),event.schema())
			: event).toList();
		ProjectPack duplicated = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pageIds(),
			minecraft.pages(), minecraft.presets(), minecraft.layerNames(), events, minecraft.metrics(),
			minecraft.propertySchemas(), minecraft.sessionTopology(), List.of());
		assertThatThrownBy(() -> PackValidator.validate(duplicated)).hasMessageContaining("enriched key country");
	}

	@Test
	void rejectsMalformedPropertySchemasAtLoad() throws Exception {
		List<EventDescriptor> notAnObject = List.of(new EventDescriptor("probe.ping", "Ping", List.of("backend"), false,
			List.of(), List.of(), List.of(),objectMapper.readTree("[]")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(notAnObject)).hasMessageContaining("JSON object");

		List<EventDescriptor> badKeyword = List.of(new EventDescriptor("probe.ping", "Ping", List.of("backend"), false,
			List.of(), List.of(), List.of(),objectMapper.readTree("{\"type\": 5}")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(badKeyword)).hasMessageContaining("probe.ping");
	}

	@Test
	void rejectsEnumEventFieldsWithBadValues() {
		ProjectPack minecraft = minecraftPack();
		assertThatThrownBy(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
			List.of(new EventField("platform", ValueFormat.ENUM, null)))))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("needs a values list");
		assertThatThrownBy(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
			List.of(new EventField("platform", ValueFormat.ENUM, List.of("java", "java"))))))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("lists value java twice");
		assertThatThrownBy(() -> PackValidator.validate(withNetworkJoinFields(minecraft,
			List.of(new EventField("platform", ValueFormat.TEXT, List.of("java"))))))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("only allowed with format ENUM");
	}

	private ProjectPack withNetworkJoinFields(ProjectPack pack, List<EventField> fields) {
		List<EventDescriptor> events = pack.events().stream().map((event) -> event.name().equals("network.join")
			? new EventDescriptor(event.name(), event.label(), event.layers(), event.firstActivity(), fields,
				event.enriched(), List.of(),event.schema())
			: event).toList();
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pack.pages(), pack.presets(),
			pack.layerNames(), events, pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of());
	}

	private ProjectPack minecraftPack() {
		return new PackRegistry(objectMapper, List.of("minecraft"), SESSION_TOPOLOGY_IDS, Set.of("minecraft_servers")).require("minecraft");
	}

	private ProjectPack withPreset(ProjectPack pack, String presetJson) throws Exception {
		ActorRules rules = objectMapper.readValue(presetJson, ActorRules.class);
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pack.pages(), Map.of("minecraft", rules),
			pack.layerNames(), pack.events(), pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of());
	}

	private ProjectPack withPages(ProjectPack pack, List<String> pages) {
		return new ProjectPack(pack.type(), pack.label(), pack.pageIds(), pages, pack.presets(), pack.layerNames(),
			pack.events(), pack.metrics(), pack.propertySchemas(), pack.sessionTopology(), List.of());
	}
}
