package cc.fascinated.prism.identity.auth.service.twofactor;

import cc.fascinated.prism.common.security.crypto.AesGcm;
import cc.fascinated.prism.identity.auth.config.TotpProperties;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Encrypts TOTP secrets with AES-256-GCM. The stored blob is {@code [key id length][key id][12-byte IV][ciphertext
 * and tag]}; the key id lets a secret made with a retired key be recognised instead of failing as garbage, and the
 * user id is authenticated data, so a blob copied onto another account does not decrypt.
 */
@Component
public class TotpSecretCipher {

	private final SecretKeySpec key;
	private final byte[] keyId;

	public TotpSecretCipher(TotpProperties properties) {
		this.key = new SecretKeySpec(properties.keyBytes(), "AES");
		this.keyId = properties.encryptionKeyId().getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Encrypts a secret for a user.
	 *
	 * @param userId the owner, bound into the ciphertext
	 * @param secret the Base32 TOTP secret
	 * @return the blob to store
	 */
	public byte[] encrypt(UUID userId, String secret) {
		try {
			byte[] sealed = AesGcm.seal(key, aad(userId), secret.getBytes(StandardCharsets.UTF_8));
			return ByteBuffer.allocate(1 + keyId.length + sealed.length).put((byte) keyId.length).put(keyId).put(sealed)
				.array();
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Could not encrypt the TOTP secret", exception);
		}
	}

	/**
	 * Decrypts a stored secret.
	 *
	 * @param userId the owner the blob was made for
	 * @param blob the stored bytes
	 * @return the Base32 TOTP secret
	 * @throws IllegalStateException when the blob was made with another key or does not belong to the user
	 */
	public String decrypt(UUID userId, byte[] blob) {
		ByteBuffer buffer = ByteBuffer.wrap(blob);
		byte[] storedKeyId = new byte[buffer.get() & 0xFF];
		buffer.get(storedKeyId);
		if (!Arrays.equals(storedKeyId, keyId)) {
			throw new IllegalStateException("The TOTP secret was encrypted with key '"
				+ new String(storedKeyId, StandardCharsets.UTF_8) + "', which is not the configured key");
		}
		try {
			return new String(AesGcm.open(key, aad(userId), buffer), StandardCharsets.UTF_8);
		} catch (GeneralSecurityException exception) {
			throw new IllegalStateException("Could not decrypt the TOTP secret", exception);
		}
	}

	private static byte[] aad(UUID userId) {
		return ByteBuffer.allocate(16).putLong(userId.getMostSignificantBits())
			.putLong(userId.getLeastSignificantBits()).array();
	}
}
