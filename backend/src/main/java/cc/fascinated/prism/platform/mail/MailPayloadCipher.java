package cc.fascinated.prism.platform.mail;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Encrypts the template variables of a queued email with AES-256-GCM, so the emailed links and tokens never sit in
 * plaintext in the scheduler table. The stored blob is {@code [12-byte IV][ciphertext and tag]} and the recipient is
 * authenticated data, so a blob copied onto another mail does not decrypt.
 */
@Component
public class MailPayloadCipher {

	private static final int IV_BYTES = 12;
	private static final int TAG_BITS = 128;
	private static final TypeReference<Map<String, String>> VARIABLES = new TypeReference<>() {
	};

	private final SecureRandom random = new SecureRandom();
	private final SecretKeySpec key;
	private final JsonMapper jsonMapper;

	public MailPayloadCipher(OutgoingMailProperties properties, JsonMapper jsonMapper) {
		this.key = new SecretKeySpec(properties.keyBytes(), "AES");
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Encrypts the variables of one mail.
	 *
	 * @param to recipient address, bound into the ciphertext
	 * @param variables template placeholder values
	 * @return the blob to store
	 */
	byte[] encrypt(String to, Map<String, String> variables) {
		byte[] iv = new byte[IV_BYTES];
		random.nextBytes(iv);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
			cipher.updateAAD(to.getBytes(StandardCharsets.UTF_8));
			byte[] encrypted = cipher.doFinal(jsonMapper.writeValueAsBytes(variables));
			return ByteBuffer.allocate(IV_BYTES + encrypted.length).put(iv).put(encrypted).array();
		} catch (GeneralSecurityException | JacksonException exception) {
			throw new IllegalStateException("Could not encrypt the queued email", exception);
		}
	}

	/**
	 * Decrypts the variables of one mail.
	 *
	 * @param to recipient address the blob was made for
	 * @param blob the stored bytes
	 * @return the template placeholder values
	 * @throws IllegalStateException when the blob was made with another key or for another recipient
	 */
	Map<String, String> decrypt(String to, byte[] blob) {
		ByteBuffer buffer = ByteBuffer.wrap(blob);
		byte[] iv = new byte[IV_BYTES];
		buffer.get(iv);
		byte[] encrypted = new byte[buffer.remaining()];
		buffer.get(encrypted);
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
			cipher.updateAAD(to.getBytes(StandardCharsets.UTF_8));
			return jsonMapper.readValue(cipher.doFinal(encrypted), VARIABLES);
		} catch (GeneralSecurityException | JacksonException exception) {
			throw new IllegalStateException("Could not decrypt the queued email", exception);
		}
	}
}
