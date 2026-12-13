package cc.fascinated.prism.platform.mcp.guide;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The dashboard guide the model reads before it builds anything. The topics are Markdown files under
 * {@code mcp/guide}; every list of allowed values and every limit in them is a {@code {{placeholder}}} filled from the
 * code, and the whole guide is rendered once at startup so an unknown placeholder stops the application instead of
 * reaching a model.
 */
@Component
public class DashboardGuide {

	private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{([a-z_]+)}}");
	private static final String RESOURCE_DIRECTORY = "mcp/guide/";

	private final Map<GuideTopic, String> rendered = new EnumMap<>(GuideTopic.class);

	public DashboardGuide(DashboardDefinitionValidator validator, QueryProperties queryProperties) {
		Map<String, String> values = GuidePlaceholders.build(validator.schemaDocument(), queryProperties);
		for (GuideTopic topic : GuideTopic.values()) {
			rendered.put(topic, render(topic, values));
		}
	}

	private static String render(GuideTopic topic, Map<String, String> values) {
		String source = load(topic);
		return PLACEHOLDER.matcher(source).replaceAll((match) -> {
			String value = values.get(match.group(1));
			if (value == null) {
				throw new IllegalStateException(
					"Guide topic " + topic.id() + " uses the unknown placeholder {{" + match.group(1) + "}}");
			}
			return Matcher.quoteReplacement(value);
		});
	}

	private static String load(GuideTopic topic) {
		try (InputStream stream = new ClassPathResource(RESOURCE_DIRECTORY + topic.id() + ".md").getInputStream()) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8).strip();
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read guide topic " + topic.id(), exception);
		}
	}

	/**
	 * The rendered text of one topic.
	 *
	 * @param topic the topic
	 * @return Markdown
	 */
	public String text(GuideTopic topic) {
		return rendered.get(topic);
	}

	/**
	 * The index of topics, one line each.
	 *
	 * @return Markdown
	 */
	public String index() {
		return "# Dashboard guide\n\nCall get_dashboard_guide with a topic to read it. Start with overview and workflow.\n\n"
			+ Arrays.stream(GuideTopic.values()).map((topic) -> "- `" + topic.id() + "`: " + topic.summary())
				.collect(Collectors.joining("\n"));
	}

	/**
	 * Answers a guide request.
	 *
	 * @param topic a topic id, or {@code null} or blank for the index
	 * @return Markdown
	 * @throws ApiException 400 {@code unknown_topic} when no topic has the id
	 */
	public String read(String topic) {
		if (topic == null || topic.isBlank()) {
			return index();
		}
		GuideTopic found = GuideTopic.find(topic.strip()).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
			"unknown_topic", "There is no topic " + topic + ". Topics: "
				+ Arrays.stream(GuideTopic.values()).map(GuideTopic::id).collect(Collectors.joining(", "))));
		return text(found);
	}
}
