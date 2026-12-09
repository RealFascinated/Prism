package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MailPayloadCipherTests {

	private static final String KEY = "ZGV2LW9ubHktbWFpbC1lbmNyeXB0aW9uLWtleS0zMmI=";
	private static final String OTHER_KEY = "b3RoZXItbWFpbC1lbmNyeXB0aW9uLWtleS0zMmJ5dGU=";

	private static MailPayloadCipher cipher(String key) {
		return new MailPayloadCipher(new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(1), key),
			JsonMapper.builder().build());
	}

	@Test
	void roundTripsVariablesWithoutStoringThemInPlaintext() {
		Map<String, String> variables = Map.of("link", "http://localhost:3000/reset?token=SECRET-TOKEN", "name", "Ada");

		byte[] blob = cipher(KEY).encrypt("ada@example.com", variables);

		assertThat(new String(blob, StandardCharsets.ISO_8859_1)).doesNotContain("SECRET-TOKEN").doesNotContain("Ada");
		assertThat(cipher(KEY).decrypt("ada@example.com", blob)).isEqualTo(variables);
	}

	@Test
	void refusesABlobForAnotherRecipientOrKey() {
		byte[] blob = cipher(KEY).encrypt("ada@example.com", Map.of("name", "Ada"));

		assertThatThrownBy(() -> cipher(KEY).decrypt("eve@example.com", blob))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> cipher(OTHER_KEY).decrypt("ada@example.com", blob))
			.isInstanceOf(IllegalStateException.class);
	}
}
