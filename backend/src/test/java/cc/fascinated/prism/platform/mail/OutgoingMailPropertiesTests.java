package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class OutgoingMailPropertiesTests {

	private static final String KEY = "ZGV2LW9ubHktbWFpbC1lbmNyeXB0aW9uLWtleS0zMmI=";

	@Test
	void acceptsPlainAndNamedSenders() {
		assertThat(new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(1), KEY).from())
			.isEqualTo("prism@example.com");
		assertThat(new OutgoingMailProperties("Prism <prism@example.com>", Duration.ofSeconds(1), KEY).from())
			.isEqualTo("Prism <prism@example.com>");
	}

	@Test
	void rejectsAMissingOrMalformedSender() {
		assertThatThrownBy(() -> new OutgoingMailProperties(null, Duration.ofSeconds(1), KEY))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new OutgoingMailProperties("not an address", Duration.ofSeconds(1), KEY))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsAMissingOrMalformedEncryptionKey() {
		assertThatThrownBy(() -> new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(1), null))
			.hasMessageContaining("32 bytes");
		assertThatThrownBy(() -> new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(1), "dGVzdC1rZXk="))
			.hasMessageContaining("32 bytes");
		assertThatThrownBy(() -> new OutgoingMailProperties("prism@example.com", Duration.ofSeconds(1), "not base64!"))
			.hasMessageContaining("Base64");
	}
}
