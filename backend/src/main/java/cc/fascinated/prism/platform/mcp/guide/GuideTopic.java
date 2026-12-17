package cc.fascinated.prism.platform.mcp.guide;

import java.util.Arrays;
import java.util.Optional;

/**
 * The topics of the dashboard guide. Each one is the Markdown file {@code mcp/guide/<id>.md}.
 */
public enum GuideTopic {

	OVERVIEW("overview", "What a dashboard is, its top-level fields and the limits."),
	WORKFLOW("workflow", "The order to work in: discover, build, preview, validate, save."),
	LAYOUT("layout", "The 24-column grid, panel sizes and rows."),
	PANEL_TYPES("panel-types", "Each panel type, what it needs from its query and how it looks."),
	QUERIES("queries", "The query object: event, aggregation, group by, interval, metrics, cohort."),
	AGGREGATIONS("aggregations", "Every aggregation and which ones take a property."),
	FILTERS_AND_VARIABLES("filters-and-variables", "Filter operators, variables and time ranges."),
	DISPLAY_AND_FORMATS("display-and-formats", "Formats, thresholds, colors, axes and labels."),
	ACTORS("actors", "Actor queries: kinds, metric families, streams, cohorts, sessions and coverage."),
	RECIPES("recipes", "Complete panels for common goals, with the lookups to make first."),
	PITFALLS("pitfalls", "Mistakes that cost the most time and how to avoid them."),
	METRICS("metrics", "Counters, gauges and histograms: kinds, aggregations per kind, labels, cardinality, recipes."),
	INSTRUMENTING("instrumenting", "Emitting metrics from a service with the Java and TypeScript clients."),
	EXAMPLES("examples", "A complete dashboard to start from.");

	private final String id;
	private final String summary;

	GuideTopic(String id, String summary) {
		this.id = id;
		this.summary = summary;
	}

	public String id() {
		return id;
	}

	public String summary() {
		return summary;
	}

	/**
	 * Finds a topic by its id.
	 *
	 * @param id the topic id, like {@code panel-types}
	 * @return the topic, or empty when there is none
	 */
	public static Optional<GuideTopic> find(String id) {
		return Arrays.stream(values()).filter((topic) -> topic.id.equals(id)).findFirst();
	}

	/**
	 * Picks the topic that explains a validation problem, from the path it names.
	 *
	 * @param path the problem path, like {@code panels[1].grid.w}
	 * @return the topic to read to fix it
	 */
	public static GuideTopic forPath(String path) {
		if (path.contains(".display")) {
			return DISPLAY_AND_FORMATS;
		}
		if (path.contains(".grid")) {
			return LAYOUT;
		}
		if (path.contains(".filters") || path.startsWith("variables")) {
			return FILTERS_AND_VARIABLES;
		}
		if (path.contains(".query.actor_kind") || path.contains(".query.stream") || path.contains(".query.horizon_days")
			|| path.contains(".query.acquisition")) {
			return ACTORS;
		}
		if (path.contains(".query")) {
			return QUERIES;
		}
		if (path.endsWith(".type") || path.endsWith(".collapsed")) {
			return PANEL_TYPES;
		}
		if (path.startsWith("time") || path.startsWith("refresh") || path.startsWith("schema_version")
			|| path.equals("definition")) {
			return OVERVIEW;
		}
		return PITFALLS;
	}
}
