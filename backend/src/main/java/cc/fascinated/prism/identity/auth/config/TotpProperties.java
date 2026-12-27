package cc.fascinated.prism.identity.auth.config;

import cc.fascinated.prism.common.security.crypto.EncryptionKeys;
import cc.fascinated.prism.common.security.crypto.SecretMask;
import java.nio.charset.StandardCharsets;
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

	public TotpProperties {
		if (encryptionKeyId == null || encryptionKeyId.isBlank() || encryptionKeyId.getBytes(StandardCharsets.UTF_8).length > 255) {
			throw new IllegalArgumentException("prism.totp.encryption-key-id must be 1 to 255 bytes");
		}
		EncryptionKeys.requireAes256("prism.totp.encryption-key", encryptionKey);
	}

	/**
	 * Decodes the configured key.
	 *
	 * @return the raw 32 key bytes
	 */
	public byte[] keyBytes() {
		return EncryptionKeys.requireAes256("prism.totp.encryption-key", encryptionKey);
	}

	/**
	 * Hides the key, so a logged or printed settings object never exposes it.
	 *
	 * @return the settings with the key replaced by a marker
	 */
	@Override
	public String toString() {
		return "TotpProperties[encryptionKey=" + SecretMask.describe(encryptionKey) + ", encryptionKeyId="
			+ encryptionKeyId + "]";
	}
}
