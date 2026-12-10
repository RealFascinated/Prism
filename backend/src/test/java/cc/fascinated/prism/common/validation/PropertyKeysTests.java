package cc.fascinated.prism.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PropertyKeysTests {

	@Test
	void acceptsLettersDigitsAndUnderscores() {
		assertThat(PropertyKeys.isValid("plan", 64)).isTrue();
		assertThat(PropertyKeys.isValid("_x9_Y", 64)).isTrue();
	}

	@Test
	void rejectsLeadingDigitEmptyAndForeignCharacters() {
		assertThat(PropertyKeys.isValid("9plan", 64)).isFalse();
		assertThat(PropertyKeys.isValid("", 64)).isFalse();
		assertThat(PropertyKeys.isValid(null, 64)).isFalse();
		assertThat(PropertyKeys.isValid("a.b", 64)).isFalse();
		assertThat(PropertyKeys.isValid("a-b", 64)).isFalse();
		assertThat(PropertyKeys.isValid("é", 64)).isFalse();
	}

	@Test
	void enforcesMaxLength() {
		assertThat(PropertyKeys.isValid("abcd", 4)).isTrue();
		assertThat(PropertyKeys.isValid("abcde", 4)).isFalse();
	}
}
