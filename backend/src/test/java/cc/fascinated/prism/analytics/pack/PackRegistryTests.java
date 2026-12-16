package cc.fascinated.prism.analytics.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventLayer;
import cc.fascinated.prism.analytics.pack.service.EventPropertySchemas;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.pack.service.PackValidator;
import cc.fascinated.prism.common.exception.ApiException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PackRegistryTests {

	private static final String VALID_MINECRAFT_PRESET = """
		{"version": 1, "kind": "player", "label": "Player", "keyKinds": ["SECRET"],
		 "identity": {"field": "player_uuid", "format": "CANONICAL_UUID"},
		 "required": {"player_name": "TEXT", "server": "UUIDV7"}, "partition": "server",
		 "mode": "LIFECYCLE",
		 "streams": [{"id": "BACKEND", "join": "player.join", "heartbeat": "player.heartbeat",
		   "quit": "player.quit", "switchEvent": null, "graceSeconds": 60,
		   "keys": {"toServer": "to_server", "fromServer": "from_server", "maxNameLength": 64,
		     "rejoinGrace": "rejoin_grace_ms", "maxRejoinGraceMillis": 300000,
		     "activityWindow": {"activeKey": "active_ms", "windowKey": "window_ms", "maxWindowMillis": 300000}}}],
		 "inactivitySeconds": null, "activity": ["player.join", "player.heartbeat"],
		 "acquisition": [{"key": "join_host", "format": "DNS", "maxLength": 253}]}""";

	private final ObjectMapper objectMapper = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

	@Test
	void loadsBuiltInTypesWithTheirPresets() {
		PackRegistry registry = new PackRegistry(objectMapper, PackRegistry.BUILT_IN_TYPES);

		assertThat(registry.list()).extracting(ProjectPack::type).containsExactly("generic", "minecraft");
		assertThat(registry.require("generic").presets()).containsOnlyKeys("generic", "web");
		assertThat(registry.require("generic").pages()).isEmpty();
		assertThat(registry.require("minecraft").presets().get("minecraft").mode())
			.isEqualTo(ActorRules.Mode.LIFECYCLE);
	}

	@Test
	void unknownTypeIsRejectedWithoutDefault() {
		PackRegistry registry = new PackRegistry(objectMapper, PackRegistry.BUILT_IN_TYPES);

		assertThatThrownBy(() -> registry.require("nope")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> registry.require(null)).isInstanceOf(ApiException.class);
	}

	@Test
	void syntheticThirdPackLoadsWithoutCodeChanges() {
		PackRegistry registry = new PackRegistry(objectMapper, List.of("generic", "minecraft", "synthetic"));

		ProjectPack synthetic = registry.require("synthetic");
		assertThat(synthetic.label()).isEqualTo("Synthetic");
		assertThat(synthetic.presets().get("synthetic").kind()).isEqualTo("probe");
		assertThat(synthetic.events()).extracting(EventDescriptor::name).containsExactly("probe.ping");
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
			{"\"maxRejoinGraceMillis\": 300000", "\"maxRejoinGraceMillis\": -1"},
			{"\"toServer\": \"to_server\"", "\"toServer\": \"not a key\""},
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

	@Test
	void rejectsDuplicateCatalogueEntries() throws Exception {
		ProjectPack minecraft = minecraftPack();
		List<EventDescriptor> duplicated = new ArrayList<>(minecraft.events());
		duplicated.add(minecraft.events().get(0));
		ProjectPack pack = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pages(), minecraft.presets(),
			minecraft.layerNames(), duplicated, minecraft.metrics(), minecraft.propertySchemas());

		assertThatThrownBy(() -> PackValidator.validate(pack)).hasMessageContaining("declared twice");
	}

	@Test
	void rejectsUnknownPageAndLayerEventPair() throws Exception {
		ProjectPack minecraft = minecraftPack();
		ProjectPack unknownPage = new ProjectPack(minecraft.type(), minecraft.label(), List.of("nope"),
			minecraft.presets(), minecraft.layerNames(), minecraft.events(), minecraft.metrics(),
			minecraft.propertySchemas());
		assertThatThrownBy(() -> PackValidator.validate(unknownPage)).hasMessageContaining("not a known page");

		List<EventDescriptor> mislayered = new ArrayList<>(minecraft.events());
		mislayered.add(new EventDescriptor("network.bogus", "Bogus", List.of(EventLayer.BACKEND), false, List.of(),
			null));
		ProjectPack wrongLayer = new ProjectPack(minecraft.type(), minecraft.label(), minecraft.pages(),
			minecraft.presets(), minecraft.layerNames(), mislayered, minecraft.metrics(),
			minecraft.propertySchemas());
		assertThatThrownBy(() -> PackValidator.validate(wrongLayer)).hasMessageContaining("may not report");
	}

	@Test
	void rejectsMalformedPropertySchemasAtLoad() throws Exception {
		List<EventDescriptor> notAnObject = List.of(new EventDescriptor("probe.ping", "Ping",
			List.of(EventLayer.BACKEND), false, List.of(), objectMapper.readTree("[]")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(notAnObject)).hasMessageContaining("JSON object");

		List<EventDescriptor> badKeyword = List.of(new EventDescriptor("probe.ping", "Ping",
			List.of(EventLayer.BACKEND), false, List.of(), objectMapper.readTree("{\"type\": 5}")));
		assertThatThrownBy(() -> EventPropertySchemas.compile(badKeyword)).hasMessageContaining("probe.ping");
	}

	private ProjectPack minecraftPack() {
		return new PackRegistry(objectMapper, List.of("minecraft")).require("minecraft");
	}

	private ProjectPack withPreset(ProjectPack pack, String presetJson) throws Exception {
		ActorRules rules = objectMapper.readValue(presetJson, ActorRules.class);
		return new ProjectPack(pack.type(), pack.label(), pack.pages(), Map.of("minecraft", rules),
			pack.layerNames(), pack.events(), pack.metrics(), pack.propertySchemas());
	}
}
