package cc.fascinated.prism.common.security.crypto;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-GCM for stored secrets. A sealed value is {@code [12-byte IV][ciphertext and 128-bit tag]}; stored data depends on
 * that layout.
 */
public final class AesGcm {

	private static final String TRANSFORMATION = "AES/GCM/NoPadding";
	private static final int IV_BYTES = 12;
	private static final int TAG_BITS = 128;
	private static final SecureRandom RANDOM = new SecureRandom();

	/**
	 * Encrypts under a fresh random IV.
	 *
	 * @param key   the AES key
	 * @param aad   data authenticated with the value but not stored in it
	 * @param plain the bytes to encrypt
	 * @return the IV followed by the ciphertext and tag
	 * @throws GeneralSecurityException when the cipher cannot run
	 */
	public static byte[] seal(SecretKeySpec key, byte[] aad, byte[] plain) throws GeneralSecurityException {
		byte[] iv = new byte[IV_BYTES];
		RANDOM.nextBytes(iv);
		Cipher cipher = cipher(Cipher.ENCRYPT_MODE, key, iv, aad);
		byte[] encrypted = cipher.doFinal(plain);
		return ByteBuffer.allocate(IV_BYTES + encrypted.length).put(iv).put(encrypted).array();
	}

	/**
	 * Decrypts a sealed value.
	 *
	 * @param key    the AES key
	 * @param aad    the data the value was sealed with
	 * @param sealed the IV, ciphertext and tag; read to its end
	 * @return the plain bytes
	 * @throws GeneralSecurityException when the key or data does not match, or the value was altered
	 */
	public static byte[] open(SecretKeySpec key, byte[] aad, ByteBuffer sealed) throws GeneralSecurityException {
		byte[] iv = new byte[IV_BYTES];
		sealed.get(iv);
		byte[] encrypted = new byte[sealed.remaining()];
		sealed.get(encrypted);
		return cipher(Cipher.DECRYPT_MODE, key, iv, aad).doFinal(encrypted);
	}

	private static Cipher cipher(int mode, SecretKeySpec key, byte[] iv, byte[] aad) throws GeneralSecurityException {
		Cipher cipher = Cipher.getInstance(TRANSFORMATION);
		cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
		cipher.updateAAD(aad);
		return cipher;
	}
}
