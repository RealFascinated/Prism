package cc.fascinated.prism.minecraft.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.stream.Collectors;

/**
 * Checks Ed25519 signatures on update releases. The trusted key is compiled into the plugin, so a release served by a
 * compromised host cannot pass without the matching private key.
 */
public final class SignatureVerifier {

	private static final String ALGORITHM = "Ed25519";
	private static final String PACKAGED_KEY_RESOURCE = "/prism-update-public-key.pem";
	private static final String PEM_BOUNDARY_PREFIX = "-----";

	private final PublicKey publicKey;

	public SignatureVerifier(PublicKey publicKey) {
		this.publicKey = publicKey;
	}

	/**
	 * Creates a verifier for the public key packaged with the plugin.
	 *
	 * @throws IllegalStateException when the packaged key is missing or unreadable, which is a build defect
	 */
	public static SignatureVerifier fromPackagedKey() {
		try (InputStream keyStream = SignatureVerifier.class.getResourceAsStream(PACKAGED_KEY_RESOURCE)) {
			if (keyStream == null) {
				throw new IllegalStateException("packaged update key is missing: " + PACKAGED_KEY_RESOURCE);
			}
			String pem = new String(keyStream.readAllBytes(), StandardCharsets.US_ASCII);
			String base64Body = pem.lines()
				.filter((line) -> !line.startsWith(PEM_BOUNDARY_PREFIX))
				.map(String::strip)
				.collect(Collectors.joining());
			PublicKey publicKey = KeyFactory.getInstance(ALGORITHM)
				.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64Body)));
			return new SignatureVerifier(publicKey);
		} catch (IOException | GeneralSecurityException exception) {
			throw new IllegalStateException("packaged update key cannot be loaded", exception);
		}
	}

	/**
	 * Checks a detached signature over the signed message. A malformed signature counts as invalid rather than as an error,
	 * because it comes from the untrusted server.
	 *
	 * @param signedMessage the signed fields joined exactly as the backend signed them
	 * @param signatureBase64 the base64-encoded Ed25519 signature
	 * @return true only when the signature matches the message under the trusted key
	 */
	public boolean verify(String signedMessage, String signatureBase64) {
		byte[] signature;
		try {
			signature = Base64.getDecoder().decode(signatureBase64.strip());
		} catch (IllegalArgumentException exception) {
			return false;
		}
		try {
			Signature verifier = Signature.getInstance(ALGORITHM);
			verifier.initVerify(publicKey);
			verifier.update(signedMessage.getBytes(StandardCharsets.UTF_8));
			return verifier.verify(signature);
		} catch (SignatureException exception) {
			return false;
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Ed25519 verification is unavailable", exception);
		}
	}
}
