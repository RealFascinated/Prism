package cc.fascinated.prism.analytics.game.minecraft;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Covers the protocol number lookup: a number shared by several releases, a single release, and a number the enum does
 * not list, which must stay unnamed.
 */
class MinecraftProtocolVersionTests {

	@ParameterizedTest
	@CsvSource({
		"767, 1.21 & 1.21.1",
		"774, 1.21.11",
		"999,"
	})
	void byProtocolNamesOnlyTheListedNumbers(int protocol, String expectedLabel) {
		String label = MinecraftProtocolVersion.byProtocol(protocol).map(MinecraftProtocolVersion::label).orElse(null);

		assertThat(label).isEqualTo(expectedLabel);
	}
}
