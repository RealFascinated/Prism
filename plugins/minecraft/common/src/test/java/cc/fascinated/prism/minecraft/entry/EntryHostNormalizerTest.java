package cc.fascinated.prism.minecraft.entry;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

final class EntryHostNormalizerTest {

	@Test
	void testHostIsLowercasedWithoutFinalDot() {
		Assertions.assertEquals("example.com", EntryHostNormalizer.normalize("Example.COM."));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"203.0.113.7",
		"2001:db8::1",
		"bad_host.example.com",
		"example..com"
	})
	void testIpLiteralsAndMalformedHostsAreDropped(String rawHost) {
		Assertions.assertNull(EntryHostNormalizer.normalize(rawHost));
	}
}
