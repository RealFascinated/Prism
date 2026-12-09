package cc.fascinated.prism.identity.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.identity.auth.config.TotpProperties;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TotpSecretCipherTests {

	private static final String KEY = "ZGV2LW9ubHktdG90cC1lbmNyeXB0aW9uLWtleS0zMmI=";

	@Test
	void roundTripsForTheSameUser() {
		TotpSecretCipher cipher = new TotpSecretCipher(new TotpProperties(KEY, "v1"));
		UUID userId = UUID.randomUUID();

		byte[] blob = cipher.encrypt(userId, "JBSWY3DPEHPK3PXP");

		assertThat(cipher.decrypt(userId, blob)).isEqualTo("JBSWY3DPEHPK3PXP");
		assertThat(cipher.encrypt(userId, "JBSWY3DPEHPK3PXP")).isNotEqualTo(blob);
	}

	@Test
	void refusesABlobOfAnotherUserOrKey() {
		TotpSecretCipher cipher = new TotpSecretCipher(new TotpProperties(KEY, "v1"));
		byte[] blob = cipher.encrypt(UUID.randomUUID(), "JBSWY3DPEHPK3PXP");

		assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), blob)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new TotpSecretCipher(new TotpProperties(KEY, "v2")).decrypt(UUID.randomUUID(), blob))
			.hasMessageContaining("'v1'");
	}

	@Test
	void rejectsAKeyThatIsNotThirtyTwoBytes() {
		assertThatThrownBy(() -> new TotpProperties("dGVzdC1rZXk=", "v1")).hasMessageContaining("32 bytes");
		assertThatThrownBy(() -> new TotpProperties("not base64!", "v1")).hasMessageContaining("Base64");
	}
}
