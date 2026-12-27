package cc.fascinated.prism.common.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HashUtilsTests {

	private static final String ABC_HEX = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

	@Test
	void sha256HexMatchesKnownVector() {
		assertThat(HashUtils.sha256Hex("abc")).isEqualTo(ABC_HEX);
	}
}
