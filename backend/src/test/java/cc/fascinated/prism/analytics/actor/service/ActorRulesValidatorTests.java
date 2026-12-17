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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ActorRulesValidatorTests {

	private static final List<String> PLATFORMS = List.of("java", "bedrock");

	@Test
	void acceptsEnumAcquisitionWhoseValuesMatchTheEventField() {
		assertThatCode(() -> ActorRulesValidator.validate(presetWith(Map.of(), platform(PLATFORMS, 7)),
			eventsWith(new EventField("platform", ValueFormat.ENUM, PLATFORMS))))
			.doesNotThrowAnyException();
	}

	@ParameterizedTest
	@MethodSource("invalidRules")
	void rejectsInvalidAcquisitionRules(ActorRules rules, Map<String, EventDescriptor> events, String message) {
		assertThatThrownBy(() -> ActorRulesValidator.validate(rules, events))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining(message);
	}

	private static Stream<Arguments> invalidRules() {
		Map<String, EventDescriptor> platformEvents = eventsWith(new EventField("platform", ValueFormat.ENUM, PLATFORMS));
		Acquisition joinHost = new Acquisition("join_host", ValueFormat.DNS, 253, PLATFORMS, null);
		return Stream.of(
			Arguments.of(presetWith(Map.of(), platform(null, 7)), platformEvents, "needs a values list"),
			Arguments.of(presetWith(Map.of(), platform(List.of(), 7)), platformEvents, "needs a values list"),
			Arguments.of(presetWith(Map.of(), platform(List.of("java", "java"), 7)), platformEvents,
				"lists value java twice"),
			Arguments.of(presetWith(Map.of(), platform(List.of("java", " "), 7)), platformEvents,
				"values must not be blank"),
			Arguments.of(presetWith(Map.of(), platform(PLATFORMS, 3)), platformEvents, "longer than 3 characters"),
			Arguments.of(presetWith(Map.of(), joinHost),
				eventsWith(new EventField("join_host", ValueFormat.DNS, null)),
				"values are only allowed with format ENUM"),
			Arguments.of(presetWith(Map.of(), platform(PLATFORMS, 7)),
				eventsWith(new EventField("platform", ValueFormat.ENUM, List.of("java"))),
				"is not declared as a field of any event with the same format and values"),
			Arguments.of(presetWith(Map.of("platform", ValueFormat.ENUM), platform(PLATFORMS, 7)), platformEvents,
				"cannot use ENUM"));
	}

	private static Acquisition platform(List<String> values, int maxLength) {
		return new Acquisition("platform", ValueFormat.ENUM, maxLength, values, null);
	}

	private static Map<String, EventDescriptor> eventsWith(EventField... fields) {
		return Map.of("network.join", new EventDescriptor("network.join", "Network joined", List.of("proxy"), true,
			List.of(fields), List.of(), List.of(), null));
	}

	private static ActorRules presetWith(Map<String, ValueFormat> required, Acquisition... acquisition) {
		return new ActorRules(1, "player", "Player", Set.of(ApiKeyKind.SECRET),
			new Identity("player_uuid", ValueFormat.CANONICAL_UUID), required, null, Mode.NONE, List.of(), null,
			List.of(), List.of(acquisition), null);
	}
}
