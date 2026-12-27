package cc.fascinated.prism.platform.mcp.preview;

import cc.fascinated.prism.analytics.dashboard.canonical.DashboardCanonicaliser;
import cc.fascinated.prism.analytics.dashboard.layout.DashboardPanels;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.service.QueryService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.RelativeTimes;
import cc.fascinated.prism.common.validation.VariableReferences;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpPanelPreview;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpSeriesSummary;
import cc.fascinated.prism.platform.mcp.support.McpProblems;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs a single panel through the same validation and query layer a saved dashboard uses, and boils the result down
 * to what a model needs to judge it.
 */
@Component
public class PanelPreviewer {

	static final int MAX_SERIES = 10;
	static final int MAX_ROWS = 20;

	private static final Set<String> ZERO_FILLED = Set.of("count", "sum", "unique_actors", "unique");

	private final AccessService accessService;
	private final DashboardDefinitionValidator validator;
	private final QueryService queryService;
	private final PreviewHints hints;
	private final JsonMapper jsonMapper;
	private final Clock clock;

	public PanelPreviewer(AccessService accessService, DashboardDefinitionValidator validator,
		QueryService queryService, PreviewHints hints, JsonMapper jsonMapper, Clock clock) {
		this.accessService = accessService;
		this.validator = validator;
		this.queryService = queryService;
		this.hints = hints;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/**
	 * Validates and runs a panel.
	 *
	 * @param userId the caller
	 * @param projectId the project to query
	 * @param panel the panel as it would appear in a dashboard; id, title and grid may be left out
	 * @param time the {@code from} and {@code to} of the range, both required
	 * @param variables values for the {@code ${name}} filter values of the panel; a variable left out or empty drops
	 * its filter, as in the viewer
	 * @return the summary, or only the problems when the panel is not valid
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_panel} for a row or a non-object,
	 * 400 {@code invalid_time} for a missing or bad end of the range, 503 {@code query_unavailable} when the database
	 * cannot answer
	 */
	public McpPanelPreview preview(UUID userId, UUID projectId, JsonNode panel, Map<String, String> time,
		Map<String, Object> variables) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		String fromText = requireTime(time, "from");
		String toText = requireTime(time, "to");
		ObjectNode definition = wrap(prepare(panel, variables), fromText, toText);
		List<McpProblem> problems = McpProblems
			.describe(validator.collectProblems(projectId, definition));
		if (!problems.isEmpty()) {
			return new McpPanelPreview(null, null, null, null, null, null, null, null, null, null, null, null, null,
				null, null, problems, null, null);
		}
		DashboardCanonicaliser.fill(definition);
		ObjectNode canonical = (ObjectNode) definition.path("panels").path(0);
		Instant now = clock.instant();
		Instant from = RelativeTimes.resolve(fromText, now);
		Instant to = RelativeTimes.resolve(toText, now);
		ObjectNode query = (ObjectNode) canonical.path("query");
		query.put("from", from.toString());
		query.put("to", to.toString());
		boolean stat = DashboardPanels.STAT.equals(canonical.path("type").asString());
		String reduce = canonical.path("display").path("reduce").asString();
		if (stat && !query.has("metrics") && "sum".equals(reduce)) {
			toWholeRange(query);
		}
		QueryResponse response = queryService.query(userId, projectId,
			jsonMapper.treeToValue(query, QueryRequest.class));
		if (response.cells() != null) {
			return heatmap(response, userId, projectId, query, from, to);
		}
		String aggregation = firstAggregation(query);
		Double value = !stat ? null : response.columns() != null ? firstCell(response) : statValue(response, reduce, undercountsWhileFilling(query) ? to : null);
		boolean empty = stat ? isEmptyValue(value, aggregation)
			: response.columns() != null ? response.rows().isEmpty() : noPoints(response, aggregation);
		List<String> emptyHints = empty ? hints.forEmptyResult(userId, projectId, query, from, to) : null;
		return response.columns() != null ? table(response, value, empty, emptyHints)
			: series(response, value, empty, emptyHints);
	}

	/**
	 * Rewrites a series query as the one-row table the viewer runs for a stat that adds up the range, so the preview
	 * covers exactly the requested range.
	 */
	private void toWholeRange(ObjectNode query) {
		ObjectNode metric = jsonMapper.createObjectNode();
		metric.put("key", "value");
		metric.set("aggregation", query.remove("aggregation"));
		JsonNode property = query.remove("property");
		if (property != null) {
			metric.set("property", property);
		}
		JsonNode per = query.remove("per");
		if (per != null) {
			metric.set("per", per);
		}
		query.remove("interval");
		query.remove("min_interval");
		query.putArray("metrics").add(metric);
	}

	private static String firstAggregation(JsonNode query) {
		return query.has("metrics") ? query.path("metrics").path(0).path("aggregation").asString("")
			: query.path("aggregation").asString("");
	}

	private static Double firstCell(QueryResponse response) {
		List<List<Object>> rows = response.rows();
		return !rows.isEmpty() && rows.getFirst().getFirst() instanceof Number number ? number.doubleValue() : null;
	}

	/**
	 * The number a stat shows from a time series: the values of every series reduced as {@code reduce} says. A
	 * {@code last} value skips the bucket that is still filling when {@code requestedTo} is given, as the viewer does.
	 *
	 * @param requestedTo the requested end of the range, or null to use the newest bucket
	 */
	static Double statValue(QueryResponse response, String reduce, Instant requestedTo) {
		List<Long> timestamps = response.timestamps() == null ? List.of() : response.timestamps();
		int usable = timestamps.size();
		if ("last".equals(reduce) && requestedTo != null && usable >= 2) {
			long step = timestamps.get(1) - timestamps.get(0);
			if (timestamps.get(usable - 1) + step > requestedTo.getEpochSecond()) {
				usable -= 1;
			}
		}
		List<Double> present = presentValues(response, usable);
		if (present.isEmpty() && "last".equals(reduce)) {
			present = presentValues(response, timestamps.size());
		}
		if (present.isEmpty()) {
			return null;
		}
		return switch (reduce) {
			case "first" -> present.getFirst();
			case "sum" -> present.stream().mapToDouble(Double::doubleValue).sum();
			case "avg" -> present.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
			case "min" -> present.stream().mapToDouble(Double::doubleValue).min().orElseThrow();
			case "max" -> present.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
			case "last" -> present.getLast();
			default -> throw new IllegalStateException("No stat reduce named " + reduce);
		};
	}

	/**
	 * Reads one end of the requested range.
	 *
	 * @param time the range as the caller sent it
	 * @param end {@code from} or {@code to}
	 * @return the time text for that end
	 * @throws ApiException 400 {@code invalid_time} when the end is missing
	 */
	private static String requireTime(Map<String, String> time, String end) {
		String text = time.get(end);
		if (text == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_time", "time." + end + " is required");
		}
		return text;
	}

	/**
	 * Whether the bucket that is still filling holds an incomplete value: only a count, sum or unique count over raw
	 * events does. Latest, min, max, averages, percentiles and any {@code inner} query are valid in a partial bucket.
	 */
	static boolean undercountsWhileFilling(JsonNode query) {
		String aggregation = query.path("aggregation").asString("");
		return !query.has("inner")
			&& ("count".equals(aggregation) || "sum".equals(aggregation) || "rate".equals(aggregation)
				|| aggregation.startsWith("unique"));
	}

	private static List<Double> presentValues(QueryResponse response, int usable) {
		List<Double> present = new ArrayList<>();
		for (QuerySeries series : response.series()) {
			for (Double value : series.values().subList(0, Math.min(usable, series.values().size()))) {
				if (value != null) {
					present.add(value);
				}
			}
		}
		return present;
	}

	/** A stat has no data when it has no value, or a count or sum of nothing is 0. */
	private static boolean isEmptyValue(Double value, String aggregation) {
		return value == null || value == 0.0 && ZERO_FILLED.contains(aggregation);
	}

	private ObjectNode prepare(JsonNode panel, Map<String, Object> variables) {
		if (!(panel instanceof ObjectNode source)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_panel", "panel must be an object");
		}
		if (DashboardPanels.ROW.equals(source.path("type").asString())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_panel", "A row has no query to preview");
		}
		ObjectNode prepared = source.deepCopy();
		if (!prepared.has("id")) {
			prepared.put("id", "preview");
		}
		if (!prepared.has("title")) {
			prepared.put("title", "Preview");
		}
		if (!prepared.has("grid")) {
			prepared.putObject("grid").put("x", 0).put("y", 0).put("w", 12).put("h", 8);
		}
		substitute(prepared.path("query"), "filters", variables);
		substitute(prepared.path("query").path("cohort"), "filters", variables);
		return prepared;
	}

	/**
	 * Fills the {@code ${name}} filter values the way the viewer does: a variable with no value, or a number filter
	 * ({@code gt}, {@code lt}) whose value is not a number, drops its filter.
	 */
	private void substitute(JsonNode owner, String field, Map<String, Object> variables) {
		if (!(owner instanceof ObjectNode ownerObject) || !(owner.path(field) instanceof ArrayNode filters)) {
			return;
		}
		ArrayNode kept = jsonMapper.createArrayNode();
		for (JsonNode filter : filters) {
			Matcher reference = VariableReferences.REFERENCE.matcher(filter.path("value").asString(""));
			if (!(filter instanceof ObjectNode filterObject) || !reference.matches()) {
				kept.add(filter);
				continue;
			}
			Object value = variables.get(reference.group(1));
			String text = value == null || value instanceof List ? "" : value.toString();
			String operator = filter.path("op").asString();
			boolean isList = value instanceof List;
			if (!isList && text.isEmpty()) {
				continue;
			}
			if (("gt".equals(operator) || "lt".equals(operator)) && !isNumber(text)) {
				continue;
			}
			if ("in".equals(operator) && !isList) {
				filterObject.putArray("value").add(text);
			} else if ("gt".equals(operator) || "lt".equals(operator)) {
				filterObject.put("value", Double.parseDouble(text));
			} else {
				filterObject.set("value", jsonMapper.valueToTree(value));
			}
			kept.add(filterObject);
		}
		if (kept.isEmpty()) {
			ownerObject.remove(field);
		} else {
			ownerObject.set(field, kept);
		}
	}

	private static boolean isNumber(String text) {
		try {
			return Double.isFinite(Double.parseDouble(text));
		} catch (NumberFormatException exception) {
			return false;
		}
	}

	private ObjectNode wrap(ObjectNode panel, String from, String to) {
		ObjectNode definition = jsonMapper.createObjectNode();
		definition.put("schema_version", DashboardMigrator.CURRENT_VERSION);
		definition.putObject("time").put("from", from).put("to", to);
		ArrayNode panels = definition.putArray("panels");
		panels.add(panel);
		return definition;
	}

	/**
	 * Summarises a distribution: how many cells have observations, and the value range they cover.
	 */
	private McpPanelPreview heatmap(QueryResponse response, UUID userId, UUID projectId,
		ObjectNode query, Instant from, Instant to) {
		boolean empty = response.cells().isEmpty();
		List<Double> bounds = response.valueBounds();
		return new McpPanelPreview(response.from(), response.to(), response.interval(), null, response.cells().size(),
			empty ? null : bounds.getFirst(), empty ? null : bounds.getLast(), null, null, null, null, null, null, null,
			empty ? true : null, null, empty ? hints.forEmptyResult(userId, projectId, query, from, to) : null,
			response.coverage());
	}

	private static McpPanelPreview table(QueryResponse response, Double value, boolean empty, List<String> hints) {
		List<List<Object>> rows = response.rows();
		boolean cut = rows.size() > MAX_ROWS;
		return new McpPanelPreview(response.from(), response.to(), null, null, null, null, null, null, value, null,
			response.columns(), cut ? rows.subList(0, MAX_ROWS) : rows, response.totalRows(),
			cut || Boolean.TRUE.equals(response.truncated()), empty ? true : null, null, hints, response.coverage());
	}

	/**
	 * Whether a series result has nothing to show: no value at all, or only zeros from an aggregation that reads 0
	 * for no events (a zero average, minimum or maximum is a real value).
	 */
	private static boolean noPoints(QueryResponse response, String aggregation) {
		boolean counting = ZERO_FILLED.contains(aggregation);
		return response.series().stream().flatMap((series) -> series.values().stream())
			.noneMatch((value) -> value != null && (!counting || value != 0.0));
	}

	private static McpPanelPreview series(QueryResponse response, Double statValue, boolean empty, List<String> hints) {
		DoubleSummaryStatistics overall = new DoubleSummaryStatistics();
		List<McpSeriesSummary> summaries = new ArrayList<>();
		for (QuerySeries series : response.series()) {
			DoubleSummaryStatistics statistics = new DoubleSummaryStatistics();
			Double last = null;
			for (Double value : series.values()) {
				if (value != null) {
					statistics.accept(value);
					overall.accept(value);
					last = value;
				}
			}
			if (summaries.size() < MAX_SERIES) {
				summaries.add(new McpSeriesSummary(series.metric(), series.group(), (int) statistics.getCount(),
					statistics.getCount() == 0 ? null : statistics.getMin(),
					statistics.getCount() == 0 ? null : statistics.getMax(),
					statistics.getCount() == 0 ? null : statistics.getAverage(), last));
			}
		}
		boolean any = overall.getCount() > 0;
		return new McpPanelPreview(response.from(), response.to(), response.interval(), response.series().size(),
			(int) overall.getCount(), any ? overall.getMin() : null, any ? overall.getMax() : null,
			any ? overall.getAverage() : null, statValue, summaries, null, null, null, response.series().size() > MAX_SERIES,
			empty ? true : null, null, hints, response.coverage());
	}
}
