package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PublicUrlPropertiesTests {

	@Test
	void buildsLinksWithoutADoubledSlash() {
		PublicUrlProperties properties = new PublicUrlProperties("https://prism.example.com/");

		assertThat(properties.link("/reset-password", "token", "a-b_c")).isEqualTo(
			"https://prism.example.com/reset-password?token=a-b_c");
		assertThat(properties.link("/forgot-password", null, null)).isEqualTo(
			"https://prism.example.com/forgot-password");
	}

	@Test
	void rejectsAMissingOrRelativeUrl() {
		assertThatThrownBy(() -> new PublicUrlProperties(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PublicUrlProperties(" ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PublicUrlProperties("prism.example.com"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PublicUrlProperties("ftp://prism.example.com"))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
