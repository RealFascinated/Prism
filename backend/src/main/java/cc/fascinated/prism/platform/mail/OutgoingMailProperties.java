package cc.fascinated.prism.platform.mail;

import jakarta.mail.internet.AddressException;
import cc.fascinated.prism.common.security.crypto.EncryptionKeys;
import cc.fascinated.prism.common.security.crypto.SecretMask;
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

	public OutgoingMailProperties {
		if (from == null || from.isBlank()) {
			throw new IllegalArgumentException("prism.mail.from must be set");
		}
		try {
			new InternetAddress(from, true);
		} catch (AddressException exception) {
			throw new IllegalArgumentException("prism.mail.from is not a valid email address", exception);
		}
		EncryptionKeys.requireAes256("prism.mail.encryption-key", encryptionKey);
	}

	/**
	 * Decodes the configured key.
	 *
	 * @return the raw 32 key bytes
	 */
	public byte[] keyBytes() {
		return EncryptionKeys.requireAes256("prism.mail.encryption-key", encryptionKey);
	}

	/**
	 * Hides the key, so a logged or printed settings object never exposes it.
	 *
	 * @return the settings with the key replaced by a marker
	 */
	@Override
	public String toString() {
		return "OutgoingMailProperties[from=" + from + ", retryBackoff=" + retryBackoff + ", encryptionKey="
			+ SecretMask.describe(encryptionKey) + "]";
	}
}
