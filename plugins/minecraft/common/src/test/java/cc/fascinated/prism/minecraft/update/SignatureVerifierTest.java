package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.sign;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;

final class SignatureVerifierTest {

	private static final String SIGNED_MESSAGE = "prism-plugin-v1\npaper\n1.2.0";
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();
	private static final KeyPair FOREIGN_KEYS = generateKeyPair();

	@Test
	void testAcceptsMessageSignedWithTrustedKey() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());
		String signature = sign(TRUSTED_KEYS.getPrivate(), SIGNED_MESSAGE.getBytes(StandardCharsets.UTF_8));

		assertTrue(verifier.verify(SIGNED_MESSAGE, signature));
	}

	@Test
	void testRejectsSignatureFromWrongKey() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());
		String signature = sign(FOREIGN_KEYS.getPrivate(), SIGNED_MESSAGE.getBytes(StandardCharsets.UTF_8));

		assertFalse(verifier.verify(SIGNED_MESSAGE, signature));
	}

	@Test
	void testRejectsMalformedSignature() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());

		assertFalse(verifier.verify(SIGNED_MESSAGE, "!!not-base64!!"));
	}
}
