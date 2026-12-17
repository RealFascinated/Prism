package cc.fascinated.prism.minecraft.entry;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;

final class EntryHostNormalizerTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"Example.COM.|example.com",
		"play.example.net|play.example.net",
		"localhost|localhost"
	})
	void testHostIsLowercasedWithoutFinalDot(String rawHost, String expected) {
		Assertions.assertEquals(expected, EntryHostNormalizer.normalize(rawHost));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
		"203.0.113.7",
		"2001:db8::1",
		"bad_host.example.com",
		"example..com",
		"exa\u0000mple.com",
		"-leading.example.com"
	})
	void testIpLiteralsAndMalformedHostsAreDropped(String rawHost) {
		Assertions.assertNull(EntryHostNormalizer.normalize(rawHost));
	}

	@ParameterizedTest
	@NullSource
	void testAbsentHostStaysAbsent(String rawHost) {
		Assertions.assertNull(EntryHostNormalizer.normalize(rawHost));
	}
}
