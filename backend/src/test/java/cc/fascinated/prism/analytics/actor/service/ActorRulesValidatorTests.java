package cc.fascinated.prism.analytics.actor.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ActorRulesValidatorTests {

	private static final List<String> PLATFORMS = List.of("java", "bedrock");

	@Test
	void acceptsEnumAcquisitionWhoseValuesMatchTheEventField() {
		assertThatCode(() -> ActorRulesValidator.validate(presetWith(Map.of(), platform(PLATFORMS, 7)),
			eventsWith(new EventField("platform", ValueFormat.ENUM, PLATFORMS))))
			.doesNotThrowAnyException();
	}

	@Test
	void rejectsEnumWithoutValues() {
		assertRejected(presetWith(Map.of(), platform(null, 7)), "needs a values list");
		assertRejected(presetWith(Map.of(), platform(List.of(), 7)), "needs a values list");
	}

	@Test
	void rejectsRepeatedValues() {
		assertRejected(presetWith(Map.of(), platform(List.of("java", "java"), 7)), "lists value java twice");
	}

	@Test
	void rejectsBlankValues() {
		assertRejected(presetWith(Map.of(), platform(List.of("java", " "), 7)), "values must not be blank");
	}

	@Test
	void rejectsValuesLongerThanTheMaxLength() {
		assertRejected(presetWith(Map.of(), platform(PLATFORMS, 3)), "longer than 3 characters");
	}

	@Test
	void rejectsValuesOnAFormatThatIgnoresThem() {
		Acquisition joinHost = new Acquisition("join_host", ValueFormat.DNS, 253, PLATFORMS);
		assertThatThrownBy(() -> ActorRulesValidator.validate(presetWith(Map.of(), joinHost),
			eventsWith(new EventField("join_host", ValueFormat.DNS, null))))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("values are only allowed with format ENUM");
	}

	@Test
	void rejectsAcquisitionValuesThatDifferFromTheEventField() {
		assertThatThrownBy(() -> ActorRulesValidator.validate(presetWith(Map.of(), platform(PLATFORMS, 7)),
			eventsWith(new EventField("platform", ValueFormat.ENUM, List.of("java")))))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("is not declared as a field of any event with the same format and values");
	}

	@Test
	void rejectsEnumOnARequiredKey() {
		assertRejected(presetWith(Map.of("platform", ValueFormat.ENUM), platform(PLATFORMS, 7)),
			"cannot use ENUM");
	}

	private static void assertRejected(ActorRules rules, String message) {
		assertThatThrownBy(() -> ActorRulesValidator.validate(rules, eventsWith(new EventField("platform",
			ValueFormat.ENUM, PLATFORMS))))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining(message);
	}

	private static Acquisition platform(List<String> values, int maxLength) {
		return new Acquisition("platform", ValueFormat.ENUM, maxLength, values);
	}

	private static Map<String, EventDescriptor> eventsWith(EventField... fields) {
		return Map.of("network.join", new EventDescriptor("network.join", "Network joined", List.of("proxy"), true,
			List.of(fields), List.of(), List.of(), null));
	}

	private static ActorRules presetWith(Map<String, ValueFormat> required, Acquisition... acquisition) {
		return new ActorRules(1, "player", "Player", Set.of(ApiKeyKind.SECRET),
			new Identity("player_uuid", ValueFormat.CANONICAL_UUID), required, null, Mode.NONE, List.of(), null,
			List.of(), List.of(acquisition));
	}
}
