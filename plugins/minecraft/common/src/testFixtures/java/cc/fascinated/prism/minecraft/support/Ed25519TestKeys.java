package cc.fascinated.prism.minecraft.support;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;

/**
 * Generates throwaway Ed25519 keys and signs bytes the way the release pipeline does, for update tests.
 */
public final class Ed25519TestKeys {

	/**
	 * Creates a new random Ed25519 key pair.
	 */
	public static KeyPair generateKeyPair() {
		try {
			return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Ed25519 is not available", exception);
		}
	}

	/**
	 * Signs the bytes and returns the base64 signature the backend puts in each release build.
	 */
	public static String sign(PrivateKey privateKey, byte[] content) {
		try {
			Signature signer = Signature.getInstance("Ed25519");
			signer.initSign(privateKey);
			signer.update(content);
			return Base64.getEncoder().encodeToString(signer.sign());
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Ed25519 signing failed", exception);
		}
	}
}
