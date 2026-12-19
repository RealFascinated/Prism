package cc.fascinated.prism.minecraft.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.util.HexFormat;

/**
 * Builds update responses for the paper platform the way the release pipeline signs them, so update tests exercise the same
 * signed message the plugin verifies.
 */
public final class UpdateReleaseFixtures {

	private static final String PLATFORM = "paper";
	private static final String SIGNED_MESSAGE_TAG = "prism-plugin-v1";

	/**
	 * Returns the backend response for one release with a single paper build.
	 */
	public static String releaseJson(String version, String file, String sha256, long size, String downloadUrl, String signature) {
		return """
			{"version":"%s","releasedAt":"2026-12-01T00:00:00Z","platforms":{"%s":{"downloadUrl":"%s","file":"%s","sha256":"%s","size":%d,"signature":"%s"}}}"""
			.formatted(version, PLATFORM, downloadUrl, file, sha256, size, signature);
	}

	/**
	 * Signs the paper build fields the way the release pipeline does.
	 */
	public static String signRelease(PrivateKey privateKey, String version, String file, String sha256, long size) {
		String signedMessage = "%s\n%s\n%s\n%s\n%s\n%d".formatted(SIGNED_MESSAGE_TAG, PLATFORM, version, file, sha256, size);
		return Ed25519TestKeys.sign(privateKey, signedMessage.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Returns the lowercase hex SHA-256 of the content.
	 */
	public static String sha256Hex(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}
}
