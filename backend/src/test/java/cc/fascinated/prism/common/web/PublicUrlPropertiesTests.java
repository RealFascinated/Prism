package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;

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
}
