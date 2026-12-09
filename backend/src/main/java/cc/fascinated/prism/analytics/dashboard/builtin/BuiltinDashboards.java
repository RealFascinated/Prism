package cc.fascinated.prism.analytics.dashboard.builtin;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The dashboards Prism defines in code. They ship as classpath resources at the current {@code schema_version}, are
 * never stored and follow every deploy; the viewer renders them like any stored dashboard.
 */
@Component
public class BuiltinDashboards {

	public static final String PROJECT_OVERVIEW_RESOURCE = "dashboards/project-overview.json";
	public static final String PRISM_METRICS_RESOURCE = "dashboards/prism-metrics.json";

	private final JsonNode projectOverview;
	private final JsonNode prismMetrics;

	public BuiltinDashboards(JsonMapper jsonMapper) {
		this.projectOverview = read(jsonMapper, PROJECT_OVERVIEW_RESOURCE);
		this.prismMetrics = read(jsonMapper, PRISM_METRICS_RESOURCE);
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

	private static JsonNode read(JsonMapper jsonMapper, String resource) {
		try (InputStream stream = new ClassPathResource(resource).getInputStream()) {
			return jsonMapper.readTree(stream);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read " + resource, exception);
		}
	}
}
