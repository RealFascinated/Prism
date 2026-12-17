package cc.fascinated.prism.minecraft.vote;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class VoteSiteNameTest {

	@Test
	void testTrimsSurroundingWhitespace() {
		assertEquals(Optional.of("Planet Minecraft"), VoteSiteName.normalize("  Planet Minecraft \t"));
	}

	@Test
	void testAcceptsNamesUpToSixtyFourCharacters() {
		String longest = "a".repeat(64);

		assertEquals(Optional.of(longest), VoteSiteName.normalize(longest));
	}

	@Test
	void testRejectsNamesLongerThanSixtyFourCharacters() {
		assertTrue(VoteSiteName.normalize("a".repeat(65)).isEmpty());
	}

	@Test
	void testRejectsMissingName() {
		assertTrue(VoteSiteName.normalize(null).isEmpty());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "-leading-dash", "has/slash", "tab\tinside", "emoji\u2764"})
	void testRejectsNamesOutsideTheAcceptedForm(String reportedName) {
		assertTrue(VoteSiteName.normalize(reportedName).isEmpty());
	}
}
