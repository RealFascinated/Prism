package cc.fascinated.prism.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PropertyKeysTests {

	static Stream<Arguments> keys() {
		return Stream.of(
			Arguments.of("plan", 64, true),
			Arguments.of("_x9_Y", 64, true),
			Arguments.of("abcd", 4, true),
			Arguments.of("abcde", 4, false),
			Arguments.of("9plan", 64, false),
			Arguments.of("", 64, false),
			Arguments.of(null, 64, false),
			Arguments.of("a.b", 64, false),
			Arguments.of("a-b", 64, false),
			Arguments.of("é", 64, false));
	}

	@ParameterizedTest(name = "\"{0}\" within {1} is valid: {2}")
	@MethodSource("keys")
	void acceptsOnlyLettersDigitsAndUnderscoresWithinTheMaxLength(String key, int maxLength, boolean valid) {
		assertThat(PropertyKeys.isValid(key, maxLength)).isEqualTo(valid);
	}
}
