package cc.fascinated.prism.minecraft.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClientBrandTest {

	@ParameterizedTest
	@CsvSource({"Vanilla,vanilla", "fabric,fabric", "Lunar Client,lunar-client", "forge.v2_1,forge.v2_1"})
	void aBrandIsFoldedToLowercaseTokenCharacters(String brand, String expected) {
		assertEquals(expected, ClientBrand.normalize(brand));
	}

	@Test
	void aBrandLongerThanTheLimitIsCut() {
		String brand = "a".repeat(ClientBrand.MAX_LENGTH + 10);

		assertEquals("a".repeat(ClientBrand.MAX_LENGTH), ClientBrand.normalize(brand));
	}

	@ParameterizedTest
	@CsvSource(value = {"NULL", "'   '"}, nullValues = "NULL")
	void anUnknownOrBlankBrandIsNull(String brand) {
		assertNull(ClientBrand.normalize(brand));
	}
}
