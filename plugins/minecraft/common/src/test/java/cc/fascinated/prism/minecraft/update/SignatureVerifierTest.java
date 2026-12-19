package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.sign;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;

final class SignatureVerifierTest {

	private static final byte[] MANIFEST = "{\"version\":\"1.2.0\"}".getBytes(StandardCharsets.UTF_8);
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();
	private static final KeyPair FOREIGN_KEYS = generateKeyPair();

	@Test
	void testAcceptsManifestSignedWithTrustedKey() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());

		assertTrue(verifier.verify(MANIFEST, sign(TRUSTED_KEYS.getPrivate(), MANIFEST)));
	}

	@Test
	void testRejectsTamperedManifest() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());
		String signature = sign(TRUSTED_KEYS.getPrivate(), MANIFEST);
		byte[] tamperedManifest = new String(MANIFEST, StandardCharsets.UTF_8).replace("1.2.0", "9.9.9").getBytes(StandardCharsets.UTF_8);

		assertFalse(verifier.verify(tamperedManifest, signature));
	}

	@Test
	void testRejectsSignatureFromWrongKey() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());

		assertFalse(verifier.verify(MANIFEST, sign(FOREIGN_KEYS.getPrivate(), MANIFEST)));
	}

	@Test
	void testRejectsSignatureThatIsNotBase64() {
		SignatureVerifier verifier = new SignatureVerifier(TRUSTED_KEYS.getPublic());

		assertFalse(verifier.verify(MANIFEST, "not base64!!"));
	}

	@Test
	void testPackagedKeyLoadsAndRejectsForeignSignature() {
		SignatureVerifier verifier = SignatureVerifier.fromPackagedKey();

		assertFalse(verifier.verify(MANIFEST, sign(FOREIGN_KEYS.getPrivate(), MANIFEST)));
	}
}
