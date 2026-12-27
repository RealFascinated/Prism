package cc.fascinated.prism.common.security.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.identity.auth.config.TotpProperties;
import cc.fascinated.prism.platform.mail.OutgoingMailProperties;
import cc.fascinated.prism.platform.storage.StorageProperties;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Settings records that hold secrets, and the shared key check they use at startup.
 */
class EncryptionKeysTests {

	private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
	private static final String SECRET = "super-secret-value-that-must-not-print";

	@Test
	void regressionSettingsToStringNeverPrintsSecrets() {
		assertThat(new StorageProperties("https://s3.example.com", "eu", "bucket", "access", SECRET, false).toString())
			.doesNotContain(SECRET)
			.contains("<set>");
		assertThat(new TotpProperties(KEY, "key-1").toString()).doesNotContain(KEY).contains("<set>");
		assertThat(new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(30), KEY).toString())
			.doesNotContain(KEY)
			.contains("<set>");
	}

	@Test
	void aValidAes256KeyDecodesToItsBytes() {
		assertThat(EncryptionKeys.requireAes256("prism.test.key", KEY)).hasSize(32);
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {"not base64!", "c2hvcnQ="})
	void aMissingMalformedOrWrongLengthKeyIsRejected(String configured) {
		assertThatThrownBy(() -> EncryptionKeys.requireAes256("prism.test.key", configured))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
