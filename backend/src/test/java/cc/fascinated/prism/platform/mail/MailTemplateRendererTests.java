package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class MailTemplateRendererTests {

	private final MailTemplateRenderer renderer = new MailTemplateRenderer();

	@Test
	void rendersTextAndHtmlForEveryTemplate() {
		Map<String, String> variables = Map.of("name", "Ada", "inviter", "Ada", "org", "Acme", "link",
			"https://prism.test/x?token=abc", "expiresIn", "1 hour");
		for (MailTemplate template : MailTemplate.values()) {
			MailTemplateRenderer.RenderedMail mail = renderer.render(template, variables);
			assertThat(mail.subject()).isEqualTo(template.subject());
			assertThat(mail.text()).contains("Ada").doesNotContain("{{");
			assertThat(mail.html()).contains("Ada").doesNotContain("{{");
		}
	}

	@Test
	void escapesValuesInHtmlOnly() {
		MailTemplateRenderer.RenderedMail mail = renderer.render(MailTemplate.PASSWORD_CHANGED,
			Map.of("name", "<b>Ada</b>", "link", "https://prism.test/x?a=1&b=2"));

		assertThat(mail.text()).contains("<b>Ada</b>").contains("a=1&b=2");
		assertThat(mail.html()).contains("&lt;b&gt;Ada&lt;/b&gt;").contains("a=1&amp;b=2").doesNotContain("<b>Ada");
	}

	@Test
	void failsOnAMissingValue() {
		assertThatThrownBy(() -> renderer.render(MailTemplate.PASSWORD_RESET, Map.of("name", "Ada")))
			.isInstanceOf(IllegalStateException.class).hasMessageContaining("No value for mail placeholder");
	}
}
