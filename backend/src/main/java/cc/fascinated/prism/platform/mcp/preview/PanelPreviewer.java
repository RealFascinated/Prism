package cc.fascinated.prism.platform.mcp.preview;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.service.QueryService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.RelativeTimes;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.mcp.dto.McpPanelPreview;
import cc.fascinated.prism.platform.mcp.dto.McpProblem;
import cc.fascinated.prism.platform.mcp.dto.McpSeriesSummary;
import cc.fascinated.prism.platform.mcp.support.McpProblems;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

	private static final Pattern VARIABLE_REFERENCE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");
	private static final String DEFAULT_FROM = "now-24h";
	private static final String DEFAULT_TO = "now";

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
	 * @param time the {@code from} and {@code to} of the range; either may be left out
	 * @param variables values for the {@code ${name}} filter values of the panel
	 * @return the summary, or only the problems when the panel is not valid
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_panel} for a row or a non-object,
	 * 400 {@code invalid_time}, 503 {@code query_unavailable} when the database cannot answer
	 */
	public McpPanelPreview preview(UUID userId, UUID projectId, JsonNode panel, Map<String, String> time,
		Map<String, Object> variables) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		ObjectNode prepared = prepare(panel, variables);
		List<McpProblem> problems = McpProblems
			.describe(validator.collectProblems(projectId, wrap(prepared)));
		if (!problems.isEmpty()) {
			return new McpPanelPreview(null, null, null, null, null, null, null, null, null, null, null, null, null,
				null, problems, null);
		}
		Instant now = clock.instant();
		Instant from = RelativeTimes.resolve(time.getOrDefault("from", DEFAULT_FROM), now);
		Instant to = RelativeTimes.resolve(time.getOrDefault("to", DEFAULT_TO), now);
		ObjectNode query = (ObjectNode) prepared.path("query");
		query.put("from", from.toString());
		query.put("to", to.toString());
		QueryResponse response = queryService.query(userId, projectId,
			jsonMapper.treeToValue(query, QueryRequest.class));
		boolean empty = response.columns() != null ? response.rows().isEmpty() : noPoints(response);
		List<String> emptyHints = empty ? hints.forEmptyResult(userId, projectId, query, from, to) : null;
		return response.columns() != null ? table(response, emptyHints) : series(response, empty, emptyHints);
	}

	private ObjectNode prepare(JsonNode panel, Map<String, Object> variables) {
		if (!(panel instanceof ObjectNode source)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_panel", "panel must be an object");
		}
		if ("row".equals(source.path("type").asString())) {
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
		substitute(prepared.path("query").path("filters"), variables);
		substitute(prepared.path("query").path("cohort").path("filters"), variables);
		return prepared;
	}

	private void substitute(JsonNode filters, Map<String, Object> variables) {
		for (JsonNode filter : filters) {
			if (!(filter instanceof ObjectNode filterObject)) {
				continue;
			}
			Matcher reference = VARIABLE_REFERENCE.matcher(filter.path("value").asString(""));
			if (reference.matches() && variables.containsKey(reference.group(1))) {
				filterObject.set("value", jsonMapper.valueToTree(variables.get(reference.group(1))));
			}
		}
	}

	private ObjectNode wrap(ObjectNode panel) {
		ObjectNode definition = jsonMapper.createObjectNode();
		definition.put("schema_version", DashboardMigrator.CURRENT_VERSION);
		definition.putObject("time").put("from", DEFAULT_FROM).put("to", DEFAULT_TO);
		ArrayNode panels = definition.putArray("panels");
		panels.add(panel);
		return definition;
	}

	private static McpPanelPreview table(QueryResponse response, List<String> hints) {
		List<List<Object>> rows = response.rows();
		boolean cut = rows.size() > MAX_ROWS;
		return new McpPanelPreview(response.from(), response.to(), null, null, null, null, null, null, null,
			response.columns(), cut ? rows.subList(0, MAX_ROWS) : rows, response.totalRows(),
			cut || Boolean.TRUE.equals(response.truncated()), rows.isEmpty() ? true : null, null, hints);
	}

	private static boolean noPoints(QueryResponse response) {
		return response.series().stream().flatMap((series) -> series.values().stream()).noneMatch((value) -> value != null && value != 0.0);
	}

	private static McpPanelPreview series(QueryResponse response, boolean empty, List<String> hints) {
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
				summaries.add(new McpSeriesSummary(series.group(), (int) statistics.getCount(),
					statistics.getCount() == 0 ? null : statistics.getMin(),
					statistics.getCount() == 0 ? null : statistics.getMax(),
					statistics.getCount() == 0 ? null : statistics.getAverage(), last));
			}
		}
		boolean any = overall.getCount() > 0;
		return new McpPanelPreview(response.from(), response.to(), response.interval(), response.series().size(),
			(int) overall.getCount(), any ? overall.getMin() : null, any ? overall.getMax() : null,
			any ? overall.getAverage() : null, summaries, null, null, null, response.series().size() > MAX_SERIES,
			empty ? true : null, null, hints);
	}
}
