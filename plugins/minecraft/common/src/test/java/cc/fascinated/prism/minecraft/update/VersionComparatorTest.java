package cc.fascinated.prism.minecraft.update;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

final class VersionComparatorTest {

	@ParameterizedTest(name = "current {0}, candidate {1} -> newer {2}")
	@CsvSource({
		"1.2.3, 1.2.2, false",
		"1.2.3, 1.2.3, false",
		"1.9.0, 1.10.0, true",
		"1.2.3-SNAPSHOT, 1.2.3, true",
		"1.2.3, 1.2.3-SNAPSHOT, false",
		"1.2, 1.2.0, false",
	})
	void testIsNewer(String current, String candidate, boolean expectedNewer) {
		assertEquals(expectedNewer, VersionComparator.isNewer(current, candidate));
	}

	@ParameterizedTest(name = "current {0}, candidate {1} -> newer {2}")
	@CsvSource({
		"1.2.3-rc9, 1.2.3-rc10, true",
		"1.2.3-rc10, 1.2.3-rc9, false",
	})
	void regressionNumberedSuffixesCompareAsNumbers(String current, String candidate, boolean expectedNewer) {
		assertEquals(expectedNewer, VersionComparator.isNewer(current, candidate));
	}
}
