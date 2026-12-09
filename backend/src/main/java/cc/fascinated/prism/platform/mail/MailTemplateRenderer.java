package cc.fascinated.prism.platform.mail;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Fills the {@code {{placeholder}}} slots of the text and HTML bodies in {@code resources/mail/}. Every template is
 * loaded at startup, so a missing file fails the boot and not the first send. Values are HTML-escaped in the HTML body.
 */
@Component
public class MailTemplateRenderer {

	private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

	/**
	 * A finished email.
	 *
	 * @param subject the subject line
	 * @param text the plain-text body
	 * @param html the HTML body
	 */
	public record RenderedMail(String subject, String text, String html) {
	}

	private final Map<MailTemplate, String> texts = new EnumMap<>(MailTemplate.class);
	private final Map<MailTemplate, String> htmls = new EnumMap<>(MailTemplate.class);

	public MailTemplateRenderer() {
		for (MailTemplate template : MailTemplate.values()) {
			texts.put(template, load(template.resourceName() + ".txt"));
			htmls.put(template, load(template.resourceName() + ".html"));
		}
	}

	/**
	 * Renders an email.
	 *
	 * @param template which email
	 * @param variables values for the placeholders
	 * @return the subject and both bodies
	 * @throws IllegalStateException when the template uses a placeholder that has no value
	 */
	public RenderedMail render(MailTemplate template, Map<String, String> variables) {
		return new RenderedMail(template.subject(), fill(texts.get(template), variables, false),
			fill(htmls.get(template), variables, true));
	}

	private static String fill(String body, Map<String, String> variables, boolean escape) {
		return PLACEHOLDER.matcher(body).replaceAll((match) -> {
			String value = variables.get(match.group(1));
			if (value == null) {
				throw new IllegalStateException("No value for mail placeholder " + match.group(1));
			}
			return Matcher.quoteReplacement(escape ? HtmlUtils.htmlEscape(value) : value);
		});
	}

	private static String load(String name) {
		try {
			return new ClassPathResource("mail/" + name).getContentAsString(StandardCharsets.UTF_8);
		} catch (IOException exception) {
			throw new UncheckedIOException("Missing mail template " + name, exception);
		}
	}
}
