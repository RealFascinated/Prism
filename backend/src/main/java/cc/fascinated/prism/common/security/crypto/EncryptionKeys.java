package cc.fascinated.prism.common.security.crypto;

import java.util.Base64;

/**
 * Validates and decodes the AES-256 keys that encrypt stored secrets. Settings classes call this at startup, so a bad
 * key stops the app instead of surfacing later as unreadable data.
 */
public final class EncryptionKeys {

	private static final int AES_256_KEY_BYTES = 32;

	/**
	 * Decodes a configured key and checks its length.
	 *
	 * @param propertyName the property the key is bound from, named in the error message
	 * @param configured Base64 text of the key, or {@code null} when unset
	 * @return the 32 raw key bytes
	 * @throws IllegalArgumentException when the text is not Base64 or does not decode to 32 bytes
	 */
	public static byte[] requireAes256(String propertyName, String configured) {
		byte[] key;
		try {
			key = Base64.getDecoder().decode(configured == null ? "" : configured.strip());
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException(propertyName + " must be Base64", exception);
		}
		if (key.length != AES_256_KEY_BYTES) {
			throw new IllegalArgumentException(propertyName + " must decode to 32 bytes");
		}
		return key;
	}
}
