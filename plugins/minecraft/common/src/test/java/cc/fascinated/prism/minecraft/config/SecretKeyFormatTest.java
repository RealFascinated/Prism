package cc.fascinated.prism.minecraft.config;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

final class SecretKeyFormatTest {

	@Test
	void testSecretKeyIsAccepted() {
		Assertions.assertNull(SecretKeyFormat.problemWith("prism_sk_Q7x9Lm2Vb4Kp8Rt1"));
	}

	@Test
	void testBodyAtMaximumLengthIsAcceptedAndOneMoreIsRefused() {
		Assertions.assertNull(SecretKeyFormat.problemWith("prism_sk_" + "a".repeat(120)));
		Assertions.assertNotNull(SecretKeyFormat.problemWith("prism_sk_" + "a".repeat(121)));
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"   "})
	void testBlankKeyIsRefused(String key) {
		Assertions.assertNotNull(SecretKeyFormat.problemWith(key));
	}

	@Test
	void testPublicKeyIsRefused() {
		Assertions.assertTrue(SecretKeyFormat.problemWith("prism_pk_Q7x9Lm2Vb4Kp8Rt1").contains("public key"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"Q7x9Lm2Vb4Kp8Rt1",
		"prism_Q7x9Lm2Vb4Kp8Rt1",
		"prism_sk_",
		"prism_sk_Q7x9 Lm2Vb4",
		"prism_sk_Q7x9Lm2Vb4!"
	})
	void testMalformedKeyIsRefused(String key) {
		Assertions.assertNotNull(SecretKeyFormat.problemWith(key));
	}
}
