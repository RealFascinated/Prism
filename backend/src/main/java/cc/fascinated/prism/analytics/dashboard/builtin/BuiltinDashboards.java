package cc.fascinated.prism.analytics.dashboard.builtin;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The dashboards Prism defines in code. They ship as classpath resources at the current {@code schema_version}. The
 * overview and the metrics dashboard are never stored and follow every deploy; the viewer renders them like any stored
 * dashboard. The starter is the one definition that is copied into a new dashboard.
 */
@Component
public class BuiltinDashboards {

	public static final String PROJECT_OVERVIEW_RESOURCE = "dashboards/project-overview.json";
	public static final String PRISM_METRICS_RESOURCE = "dashboards/prism-metrics.json";
	public static final String STARTER_RESOURCE = "dashboards/starter.json";

	private final JsonNode projectOverview;
	private final JsonNode prismMetrics;
	private final JsonNode starter;

	public BuiltinDashboards(JsonMapper jsonMapper) {
		this.projectOverview = read(jsonMapper, PROJECT_OVERVIEW_RESOURCE);
		this.prismMetrics = read(jsonMapper, PRISM_METRICS_RESOURCE);
		this.starter = read(jsonMapper, STARTER_RESOURCE);
	}

	/**
	 * The overview every project page opens with.
	 */
	public JsonNode projectOverview() {
		return projectOverview;
	}

	/**
	 * The dashboard of Prism's own metrics, shown to instance admins.
	 */
	public JsonNode prismMetrics() {
		return prismMetrics;
	}

	/**
	 * The definition a new dashboard starts from: one panel counting every event, so it shows data right away.
	 */
	public JsonNode starter() {
		return starter;
	}

	private static JsonNode read(JsonMapper jsonMapper, String resource) {
		try (InputStream stream = new ClassPathResource(resource).getInputStream()) {
			return jsonMapper.readTree(stream);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read " + resource, exception);
		}
	}
}
