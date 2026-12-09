package cc.fascinated.prism.identity.auth.config;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The key that encrypts stored 2FA secrets, bound from {@code prism.totp}. Startup fails when the key is not 32
 * bytes of Base64, so a typo cannot surface later as unreadable secrets.
 *
 * @param encryptionKey Base64 of a 32-byte AES key
 * @param encryptionKeyId label stored inside every encrypted secret, so a secret made with another key is recognised
 */
@ConfigurationProperties("prism.totp")
public record TotpProperties(String encryptionKey, String encryptionKeyId) {

	private static final int KEY_BYTES = 32;

	public TotpProperties {
		if (encryptionKeyId == null || encryptionKeyId.isBlank() || encryptionKeyId.getBytes(StandardCharsets.UTF_8).length > 255) {
			throw new IllegalArgumentException("prism.totp.encryption-key-id must be 1 to 255 bytes");
		}
		byte[] key;
		try {
			key = Base64.getDecoder().decode(encryptionKey == null ? "" : encryptionKey.strip());
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException("prism.totp.encryption-key must be Base64", exception);
		}
		if (key.length != KEY_BYTES) {
			throw new IllegalArgumentException("prism.totp.encryption-key must decode to 32 bytes");
		}
	}

	/**
	 * Decodes the configured key.
	 *
	 * @return the raw 32 key bytes
	 */
	public byte[] keyBytes() {
		return Base64.getDecoder().decode(encryptionKey.strip());
	}
}
