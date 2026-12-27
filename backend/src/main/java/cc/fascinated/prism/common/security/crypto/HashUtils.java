package cc.fascinated.prism.common.security.crypto;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 helpers shared by API key lookup, ingest deduplication tokens and migration checksums.
 */
public final class HashUtils {

	/**
	 * Hashes a string.
	 *
	 * @param value the text, encoded as UTF-8
	 * @return the raw 32-byte SHA-256 digest
	 */
	public static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		} catch (NoSuchAlgorithmException exception) {
			// SHA-256 is mandatory in every Java platform implementation.
			throw new IllegalStateException(exception);
		}
	}

	/**
	 * Hashes a string into printable text, for places that store or compare text rather than bytes.
	 *
	 * @param value the text, encoded as UTF-8
	 * @return the SHA-256 digest as lowercase hex
	 */
	public static String sha256Hex(String value) {
		return HexFormat.of().formatHex(sha256(value));
	}
}
