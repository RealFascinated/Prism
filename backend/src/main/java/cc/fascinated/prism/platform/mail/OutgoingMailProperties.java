package cc.fascinated.prism.platform.mail;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Duration;
import java.util.Base64;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outgoing mail settings, bound from {@code prism.mail}. The SMTP connection itself is {@code spring.mail}.
 *
 * @param from sender address, plain ({@code prism@example.com}) or with a name ({@code Prism <prism@example.com>});
 * startup fails when it is missing or malformed
 * @param retryBackoff delay before the first retry of a failed send; it doubles on each further failure, and a mail is
 * dropped after {@value MailTasks#MAX_RETRIES} retries
 * @param encryptionKey Base64 of a 32-byte AES key that encrypts the queued mail data (emailed tokens) in the task
 * table; startup fails when it is missing or malformed
 */
@ConfigurationProperties("prism.mail")
public record OutgoingMailProperties(String from, @DefaultValue("30s") Duration retryBackoff, String encryptionKey) {

	private static final int KEY_BYTES = 32;

	public OutgoingMailProperties {
		if (from == null || from.isBlank()) {
			throw new IllegalArgumentException("prism.mail.from must be set");
		}
		try {
			new InternetAddress(from, true);
		} catch (AddressException exception) {
			throw new IllegalArgumentException("prism.mail.from is not a valid email address", exception);
		}
		byte[] key;
		try {
			key = Base64.getDecoder().decode(encryptionKey == null ? "" : encryptionKey.strip());
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException("prism.mail.encryption-key must be Base64", exception);
		}
		if (key.length != KEY_BYTES) {
			throw new IllegalArgumentException("prism.mail.encryption-key must decode to 32 bytes");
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
