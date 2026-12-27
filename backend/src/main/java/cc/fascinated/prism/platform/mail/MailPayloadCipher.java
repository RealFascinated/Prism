package cc.fascinated.prism.platform.mail;

import cc.fascinated.prism.common.security.crypto.AesGcm;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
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

	private static final TypeReference<Map<String, String>> VARIABLES = new TypeReference<>() {
	};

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
		try {
			return AesGcm.seal(key, to.getBytes(StandardCharsets.UTF_8), jsonMapper.writeValueAsBytes(variables));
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
		try {
			return jsonMapper.readValue(
				AesGcm.open(key, to.getBytes(StandardCharsets.UTF_8), ByteBuffer.wrap(blob)), VARIABLES);
		} catch (GeneralSecurityException | JacksonException exception) {
			throw new IllegalStateException("Could not decrypt the queued email", exception);
		}
	}
}
