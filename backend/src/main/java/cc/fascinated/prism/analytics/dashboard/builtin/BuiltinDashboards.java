package cc.fascinated.prism.analytics.dashboard.builtin;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.dashboard.canonical.DashboardCanonicaliser;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The dashboards Prism defines in code. They ship as classpath resources at the current {@code schema_version} and are made canonical (every schema default filled) when loaded. The
 * overview and the metrics dashboard are never stored and follow every deploy; the viewer renders them like any stored
 * dashboard. The starter is the one definition that is copied into a new dashboard.
 * <p>
 * The metrics dashboard gets the panels of {@code prism-metrics-storage.json} appended below its last panel only when
 * tiered storage is on ({@code prism.clickhouse.storage-policy} is set), because the figures they show are only
 * collected then.
 */
@Component
public class BuiltinDashboards {

	private static final String PROJECT_OVERVIEW_RESOURCE = "dashboards/project-overview.json";
	private static final String PRISM_METRICS_RESOURCE = "dashboards/prism-metrics.json";
	private static final String PRISM_METRICS_STORAGE_RESOURCE = "dashboards/prism-metrics-storage.json";
	private static final String STARTER_RESOURCE = "dashboards/starter.json";

	private final JsonNode projectOverview;
	private final JsonNode prismMetrics;
	private final JsonNode starter;

	public BuiltinDashboards(JsonMapper jsonMapper, ClickHouseProperties clickHouseProperties) {
		this.projectOverview = canonical(read(jsonMapper, PROJECT_OVERVIEW_RESOURCE));
		JsonNode metrics = read(jsonMapper, PRISM_METRICS_RESOURCE);
		boolean tieredStorage = !clickHouseProperties.storagePolicy().isEmpty();
		this.prismMetrics = canonical(tieredStorage
			? withStoragePanels(metrics, read(jsonMapper, PRISM_METRICS_STORAGE_RESOURCE)) : metrics);
		this.starter = canonical(read(jsonMapper, STARTER_RESOURCE));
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

	/**
	 * Appends the storage panels below the lowest panel of the dashboard, moving them down by that much.
	 */
	private static JsonNode withStoragePanels(JsonNode metrics, JsonNode storage) {
		ArrayNode panels = (ArrayNode) metrics.path("panels");
		int bottom = 0;
		for (JsonNode panel : panels) {
			bottom = Math.max(bottom, panel.path("grid").path("y").asInt() + panel.path("grid").path("h").asInt());
		}
		for (JsonNode panel : storage.path("panels")) {
			ObjectNode grid = (ObjectNode) panel.path("grid");
			grid.put("y", grid.path("y").asInt() + bottom);
			panels.add(panel);
		}
		return metrics;
	}

	private static JsonNode canonical(JsonNode definition) {
		DashboardCanonicaliser.fill((ObjectNode) definition);
		return definition;
	}

	private static JsonNode read(JsonMapper jsonMapper, String resource) {
		try (InputStream stream = new ClassPathResource(resource).getInputStream()) {
			return jsonMapper.readTree(stream);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read " + resource, exception);
		}
	}
}
