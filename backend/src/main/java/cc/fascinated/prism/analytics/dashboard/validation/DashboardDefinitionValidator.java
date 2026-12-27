package cc.fascinated.prism.analytics.dashboard.validation;

import cc.fascinated.prism.analytics.query.service.actor.ActorRetentionService;
import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.common.validation.SchemaErrors;
import cc.fascinated.prism.common.validation.VariableReferences;
import cc.fascinated.prism.analytics.dashboard.canonical.DashboardCanonicaliser;
import cc.fascinated.prism.analytics.dashboard.layout.DashboardPanels;
import cc.fascinated.prism.analytics.dashboard.layout.LayoutSizes;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigrator;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.service.actor.ActorQueryService;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Checks a dashboard definition before it is stored: its shape against the JSON Schema in
 * {@code dashboard/definition.schema.json}, with the schema's limits filled in from the settings and layout constants
 * that enforce them so the two can never disagree, then the rules a schema cannot state (unique ids, panels that fit
 * the grid, variables that exist) and finally every panel query through {@link QueryCompiler}, without running it.
 * Every failure is a 400 {@code invalid_dashboard} that names where the problem is.
 */
@Component
public class DashboardDefinitionValidator {

	public static final int MAX_NAME_LENGTH = 100;

	private static final Set<String> SUMMING_REDUCES = Set.of("sum", "avg");
	private static final String ACTORS_SOURCE = "actors";
	private static final List<String> ACTORS_ONLY_FIELDS = List.of("stream", "horizon_days", "acquisition_dimension",
		"acquisition_value");
	private static final List<String> PIE_ONLY_OPTIONS = List.of("donut", "show_values", "max_slices");
	private static final Duration PROBE_RANGE = Duration.ofMinutes(30);
	private static final String SCHEMA_RESOURCE = "dashboard/definition.schema.json";
	private static final String TABLE_LIMIT_POINTER = "/$defs/query/properties/limit";
	private static final String FILTERS_POINTER = "/$defs/filters";
	private static final String GROUP_BY_POINTER = "/$defs/query/properties/group_by";
	private static final String INNER_GROUP_BY_POINTER = "/$defs/query/properties/inner/properties/group_by";
	private static final String VARIABLE_PROPERTY_POINTER = "/properties/variables/items/properties/property";
	private static final String GRID_X_POINTER = "/properties/panels/items/properties/grid/properties/x";
	private static final String GRID_W_POINTER = "/properties/panels/items/properties/grid/properties/w";
	private static final String ROW_GRID_W_POINTER = "/properties/panels/items/then/properties/grid/properties/w";

	private final QueryCompiler queryCompiler;
	private final ActorQueryService actorQueryService;
	private final IngestProperties ingestProperties;
	private final JsonMapper jsonMapper;
	private final Clock clock;
	private final JsonNode schemaDocument;
	private final Schema schema;

	public DashboardDefinitionValidator(QueryCompiler queryCompiler, ActorQueryService actorQueryService,
		IngestProperties ingestProperties, QueryProperties queryProperties, JsonMapper jsonMapper, Clock clock) {
		this.queryCompiler = queryCompiler;
		this.actorQueryService = actorQueryService;
		this.ingestProperties = ingestProperties;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
		try (InputStream stream = new ClassPathResource(SCHEMA_RESOURCE).getInputStream()) {
			this.schemaDocument = jsonMapper.readTree(stream);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read " + SCHEMA_RESOURCE, exception);
		}
		limit(schemaDocument, TABLE_LIMIT_POINTER, "maximum", queryProperties.maxGroups());
		limit(schemaDocument, FILTERS_POINTER, "maxItems", queryProperties.maxFilters());
		limit(schemaDocument, GROUP_BY_POINTER, "maxItems", queryProperties.maxGroupBy());
		limit(schemaDocument, INNER_GROUP_BY_POINTER, "maxItems", queryProperties.maxGroupBy());
		limit(schemaDocument, VARIABLE_PROPERTY_POINTER, "maxLength", ingestProperties.maxPropertyKeyLength());
		limit(schemaDocument, GRID_X_POINTER, "maximum", LayoutSizes.GRID_COLUMNS - 1);
		limit(schemaDocument, GRID_W_POINTER, "maximum", LayoutSizes.GRID_COLUMNS);
		limit(schemaDocument, ROW_GRID_W_POINTER, "const", LayoutSizes.GRID_COLUMNS);
		this.schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schemaDocument);
	}

	public JsonNode schemaDocument() {
		return schemaDocument;
	}

	/**
	 * Writes a limit of the loaded schema from the value that enforces it, so the served schema and the validator accept
	 * the same values.
	 *
	 * @param pointer the JSON pointer of the schema object that holds the limit
	 * @param keyword the limit keyword, such as {@code maxItems}
	 * @param value   the limit the code enforces
	 */
	private static void limit(JsonNode document, String pointer, String keyword, int value) {
		JsonNode node = document.at(pointer);
		if (!node.isObject()) {
			throw new IllegalStateException("The dashboard schema has no object at " + pointer);
		}
		((ObjectNode) node).put(keyword, value);
	}

	/**
	 * Validates a definition for a project.
	 *
	 * @param projectId the project the dashboard belongs to; panel queries are compiled for it but never run
	 * @param definition the submitted document
	 * @return the canonical document (every schema default filled in), as a tree and as compact JSON, with its format
	 * version
	 * @throws ApiException 400 {@code invalid_dashboard} when the document breaks the schema or has a
	 * panel whose query or filter variable is not acceptable
	 */
	public ValidatedDefinition validate(UUID projectId, JsonNode definition) {
		check(projectId, definition, (exception) -> {
			throw exception;
		}, Set.of());
		ObjectNode canonical = (ObjectNode) definition.deepCopy();
		DashboardCanonicaliser.fill(canonical);
		return new ValidatedDefinition(canonical, jsonMapper.writeValueAsString(canonical),
			canonical.path("schema_version").asInt());
	}

	/**
	 * Finds every problem of a definition instead of stopping at the first, so a caller can fix them in one pass. A
	 * variable or panel that breaks the schema is not checked further, since its other rules assume its shape.
	 *
	 * @param projectId the project the dashboard belongs to; panel queries are compiled for it but never run
	 * @param definition the submitted document
	 * @return the problems in document order, empty when {@link #validate} would accept the definition
	 */
	public List<DashboardProblem> collectProblems(UUID projectId, JsonNode definition) {
		List<DashboardProblem> problems = new ArrayList<>();
		Set<String> brokenElements = new HashSet<>();
		List<Error> errors = schema.validate(definition).stream()
			.sorted(SchemaErrors.BY_INSTANCE_LOCATION).toList();
		for (Error error : errors) {
			DashboardProblem problem = DashboardProblem.of(describe(error));
			if (!problems.contains(problem)) {
				problems.add(problem);
			}
			brokenElements.add(brokenElement(error.getInstanceLocation().toString()));
		}
		check(projectId, definition, (exception) -> {
			DashboardProblem problem = DashboardProblem.of(exception.getMessage());
			if (!problems.contains(problem)) {
				problems.add(problem);
			}
		}, brokenElements);
		return problems;
	}

	/**
	 * The variable or panel a schema error sits in, as a pointer prefix like {@code /panels/2}, or the pointer itself
	 * for an error outside both.
	 */
	private static String brokenElement(String pointer) {
		String[] segments = pointer.split("/");
		boolean element = segments.length >= 3 && ("panels".equals(segments[1]) || "variables".equals(segments[1]));
		return element ? "/" + segments[1] + "/" + segments[2] : pointer;
	}

	/**
	 * Runs every check, handing each failure to the sink. A sink that throws gives the fail-fast behaviour of
	 * {@link #validate}; one that records gives {@link #collectProblems}.
	 */
	private void check(UUID projectId, JsonNode definition, Consumer<ApiException> sink, Set<String> brokenElements) {
		attempt(sink, () -> {
			JsonNode declaredVersion = definition.path("schema_version");
			if (declaredVersion.isInt() && declaredVersion.asInt() != DashboardMigrator.CURRENT_VERSION) {
				throw invalid("schema_version: must be " + DashboardMigrator.CURRENT_VERSION);
			}
		});
		if (brokenElements.isEmpty()) {
			attempt(sink, () -> {
				List<Error> errors = schema.validate(definition);
				if (!errors.isEmpty()) {
					Error first = errors.stream()
						.min(SchemaErrors.BY_INSTANCE_LOCATION).orElseThrow();
					throw invalid(describe(first));
				}
			});
		}
		Set<String> variableNames = new HashSet<>();
		Map<String, String> actorVariableKinds = new HashMap<>();
		JsonNode variables = definition.path("variables");
		for (int index = 0; index < variables.size(); index++) {
			if (!brokenElements.contains("/variables/" + index)) {
				checkVariable(index, variables.get(index), variableNames, actorVariableKinds, sink);
			}
		}
		Set<String> ids = new HashSet<>();
		JsonNode panels = definition.path("panels");
		for (int index = 0; index < panels.size(); index++) {
			if (!brokenElements.contains("/panels/" + index)) {
				checkPanel(projectId, index, panels.get(index), ids, variableNames, actorVariableKinds, sink);
			}
		}
	}

	private static void attempt(Consumer<ApiException> sink, Runnable check) {
		try {
			check.run();
		} catch (ApiException exception) {
			sink.accept(exception);
		}
	}

	/**
	 * Words a schema failure as a path like {@code panels[1].grid.w} followed by the reason, so the caller can find
	 * the element without reading JSON pointers.
	 */
	private static String describe(Error error) {
		StringBuilder path = new StringBuilder();
		for (String segment : error.getInstanceLocation().toString().split("/")) {
			if (segment.isEmpty()) {
				continue;
			}
			if (segment.chars().allMatch(Character::isDigit)) {
				path.append('[').append(segment).append(']');
			} else {
				path.append(path.isEmpty() ? "" : ".").append(segment);
			}
		}
		return (path.isEmpty() ? "definition" : path) + ": " + reason(error, path.toString());
	}

	private static String reason(Error error, String path) {
		if ("pattern".equals(error.getKeyword()) && (path.equals("time.from") || path.equals("time.to"))) {
			return "must be now, now minus an amount (now-30m, now-24h, now-7d, now-2w) or an RFC 3339 time";
		}
		return error.getMessage();
	}

	private void checkVariable(int index, JsonNode variable, Set<String> names, Map<String, String> actorVariableKinds,
		Consumer<ApiException> sink) {
		String name = variable.path("name").asString();
		if (!names.add(name)) {
			sink.accept(invalid("variables[" + index + "]: the name " + name + " is used twice"));
		}
		String property = variable.path("property").asString();
		if (!QueryCompiler.ACTOR_FIELD.equals(property)
			&& !PropertyKeys.isValid(property, ingestProperties.maxPropertyKeyLength())) {
			sink.accept(invalid("variables[" + index + "].property: must be a property name or actor_id"));
		}
		if (QueryCompiler.ACTOR_FIELD.equals(property)) {
			actorVariableKinds.put(name, variable.path("actor_kind").asString());
		}
	}

	private void checkPanel(UUID projectId, int index, JsonNode panel, Set<String> ids, Set<String> variableNames,
		Map<String, String> actorVariableKinds, Consumer<ApiException> sink) {
		String prefix = "panels[" + index + "]";
		String type = panel.path("type").asString();
		if (!ids.add(panel.path("id").asString())) {
			sink.accept(invalid(prefix + ".id: the id " + panel.path("id").asString() + " is used twice"));
		}
		JsonNode grid = panel.path("grid");
		if (grid.path("x").asInt() + grid.path("w").asInt() > LayoutSizes.GRID_COLUMNS) {
			sink.accept(invalid(prefix + ".grid: x + w can be at most " + LayoutSizes.GRID_COLUMNS));
		}
		if (DashboardPanels.ROW.equals(type)) {
			return;
		}
		JsonNode query = panel.path("query");
		attempt(sink, () -> checkMetrics(query, type, prefix));
		attempt(sink, () -> checkPie(query, type, prefix));
		attempt(sink, () -> checkHeatmap(query, type, prefix));
		attempt(sink, () -> checkStatReduce(query, panel.path("display"), type, prefix));
		attempt(sink, () -> {
			checkActorOnlyFields(query, prefix);
			checkVariableKinds(query, actorVariableKinds, prefix);
			if (ACTORS_SOURCE.equals(query.path("source").asString())) {
				boolean charted = DashboardPanels.TIME_SERIES.equals(type) || DashboardPanels.BAR.equals(type);
				if (charted && !query.hasNonNull("interval")) {
					throw invalid(prefix + ".query.interval: a time-series or bar panel needs an interval; "
						+ "use a stat or table panel for one value over the range");
				}
				checkActorQuery(projectId, probeRequest(query, variableNames, prefix), prefix);
				return;
			}
			try {
				queryCompiler.compile(projectId, probeRequest(query, variableNames, prefix));
			} catch (ApiException exception) {
				if ("invalid_dashboard".equals(exception.getCode())) {
					throw exception;
				}
				throw invalid(prefix + ".query: " + exception.getMessage());
			}
		});
		attempt(sink, () -> checkDisplay(panel.path("display"), query, type, prefix));
	}

	/**
	 * Rejects the actor-only query fields on any source but {@code actors}, and the presence and retention matrix blocks on every panel: these
	 * answers are read through the query endpoint only.
	 *
	 * @param query a panel query
	 * @param prefix the panel's place in the document, for the message
	 * @throws ApiException 400 {@code invalid_dashboard} when a field of the actors source is used on another source, or
	 *                       when a panel asks for a presence answer
	 */
	private static void checkActorOnlyFields(JsonNode query, String prefix) {
		if (query.has("presence")) {
			throw invalid(prefix + ".query.presence: presence answers are not available on dashboards");
		}
		if (query.has("cohort_matrix")) {
			throw invalid(prefix + ".query.cohort_matrix: retention matrices are not available on dashboards");
		}
		if (query.has("distribution")) {
			throw invalid(prefix + ".query.distribution: session distributions are not available on dashboards");
		}
		if (query.has("segment_comparison")) {
			throw invalid(prefix + ".query.segment_comparison: segment comparisons are not available on dashboards");
		}
		String aggregation = query.path("aggregation").asString();
		boolean retentionAggregation = ActorRetentionService.RETENTION_CURVE.equals(aggregation)
			|| ActorRetentionService.AVERAGE_RETURN_INTERVAL.equals(aggregation);
		if (retentionAggregation && ACTORS_SOURCE.equals(query.path("source").asString())) {
			throw invalid(prefix + ".query.aggregation: " + aggregation + " is not available on dashboards");
		}
		if (ACTORS_SOURCE.equals(query.path("source").asString())) {
			return;
		}
		for (String field : ACTORS_ONLY_FIELDS) {
			if (query.has(field)) {
				throw invalid(prefix + ".query." + field + ": only the actors source has this field");
			}
		}
	}

	/**
	 * Rejects a filter that takes an actor-ID variable's value when the query names a different kind, or none. The
	 * variable's values are only actor IDs of its own kind, so the query must read that kind to match them.
	 *
	 * @param query a panel query
	 * @param actorVariableKinds the kind of each variable that holds actor IDs, by variable name
	 * @param prefix the panel's place in the document, for the message
	 * @throws ApiException 400 {@code invalid_dashboard} when a filter's variable has another kind than the query's
	 */
	private static void checkVariableKinds(JsonNode query, Map<String, String> actorVariableKinds, String prefix) {
		checkVariableKinds(query.path("filters"), query.path("actor_kind").asString(""), actorVariableKinds,
			prefix + ".query.filters");
		checkVariableKinds(query.path("cohort").path("filters"), query.path("actor_kind").asString(""),
			actorVariableKinds, prefix + ".query.cohort.filters");
	}

	private static void checkVariableKinds(JsonNode filters, String queryKind, Map<String, String> actorVariableKinds,
		String path) {
		for (int index = 0; index < filters.size(); index++) {
			Matcher reference = VariableReferences.REFERENCE.matcher(filters.get(index).path("value").asString(""));
			if (!reference.matches() || !actorVariableKinds.containsKey(reference.group(1))) {
				continue;
			}
			String variableKind = actorVariableKinds.get(reference.group(1));
			if (!variableKind.equals(queryKind)) {
				throw invalid(path + "[" + index + "]: variable " + reference.group(1) + " holds actors of kind "
					+ variableKind + ", so set actor_kind to " + variableKind);
			}
		}
	}

	/**
	 * Rejects {@code metrics} on a panel that cannot show them. A time-series panel draws one series per metric, from
	 * the events or metrics source. A stat panel may use the table form for a value no time series can give (such as
	 * unique actors over the whole range), with one metric and no {@code group_by}.
	 */
	private static void checkMetrics(JsonNode query, String type, String prefix) {
		if (!query.has("metrics")) {
			return;
		}
		if (DashboardPanels.TIME_SERIES.equals(type)) {
			if ("usage".equals(query.path("source").asString(""))) {
				throw invalid(prefix + ".query.metrics: not available with the usage source");
			}
			return;
		}
		if (query.has("interval")) {
			throw invalid(prefix + ".query.interval: only a time-series panel can combine metrics with an interval");
		}
		if (DashboardPanels.TABLE.equals(type) || DashboardPanels.PIE.equals(type)) {
			return;
		}
		if (!DashboardPanels.STAT.equals(type)) {
			throw invalid(prefix + ".query.metrics: only table, time-series, stat and pie panels can have metrics");
		}
		if (query.path("metrics").size() != 1 || !query.path("group_by").isEmpty()) {
			throw invalid(prefix + ".query.metrics: a stat panel needs exactly one metric and no group_by");
		}
	}

	/**
	 * Rejects a stat panel whose {@code reduce} adds up or averages per-bucket values that cannot be added or averaged:
	 * only {@code count} and {@code sum} buckets can (a {@code rate} can be averaged but not summed), and not when a two-stage {@code inner} query makes them. Anything
	 * else (unique counts, averages, percentiles, latest) gives a wrong number, so the stat has to use {@code metrics},
	 * which reduces the whole range in one step. {@code first}, {@code last}, {@code min} and {@code max} pick one bucket
	 * and are fine for every aggregation.
	 */
	private static void checkStatReduce(JsonNode query, JsonNode display, String type, String prefix) {
		String reduce = display.path("reduce").asString("");
		if (!DashboardPanels.STAT.equals(type) || query.has("metrics") || !SUMMING_REDUCES.contains(reduce)) {
			return;
		}
		String aggregation = query.path("aggregation").asString("");
		if (query.has("inner")) {
			throw invalid(prefix + ".display.reduce: " + reduce + " cannot be used with inner; use first, last, min or max");
		}
		if ("rate".equals(aggregation)) {
			if ("sum".equals(reduce)) {
				throw invalid(prefix + ".display.reduce: sum cannot be used with rate, because the rates of several buckets "
					+ "do not add up. Use avg, last, first, min or max, or metrics for the rate over the whole range");
			}
			return;
		}
		if (!Aggregation.isAdditive(aggregation)) {
			throw invalid(prefix + ".display.reduce: " + reduce + " only works with a count or sum aggregation. For "
				+ aggregation + " over the whole range, use metrics (one metric, no interval) or reduce first, last, min or max");
		}
	}

	/**
	 * Rejects a pie panel whose query cannot give one slice per group over the whole range: it needs exactly one
	 * {@code group_by} and exactly one metric.
	 */
	private static void checkPie(JsonNode query, String type, String prefix) {
		if (!DashboardPanels.PIE.equals(type)) {
			return;
		}
		if (query.path("group_by").size() != 1) {
			throw invalid(prefix + ".query.group_by: a pie panel needs exactly one group_by");
		}
		if (query.path("metrics").size() != 1) {
			throw invalid(prefix + ".query.metrics: a pie panel needs exactly one metric");
		}
	}

	/**
	 * Rejects a heatmap panel whose query is not a distribution of a histogram metric, and {@code value_buckets} on any
	 * other panel, which would answer in a shape the panel cannot draw.
	 */
	private static void checkHeatmap(JsonNode query, String type, String prefix) {
		if (!DashboardPanels.HEATMAP.equals(type)) {
			if (query.has("value_buckets")) {
				throw invalid(prefix + ".query.value_buckets: only heatmap panels can use this");
			}
			return;
		}
		if (!"metrics".equals(query.path("source").asString(""))) {
			throw invalid(prefix + ".query.source: a heatmap panel needs source metrics");
		}
		if (!query.has("value_buckets")) {
			throw invalid(prefix + ".query.value_buckets: a heatmap panel needs value_buckets");
		}
	}

	/**
	 * Rejects display settings for a column the panel's query does not produce: a metric key or a {@code group_by}
	 * field. Also rejects a {@code y_axis} on a panel that has no value axis, or whose {@code min} is not below its
	 * {@code max}, and a {@code reduce} on anything but a stat panel, and pie options on anything but a pie panel, a {@code legend} on panels without one, and {@code smooth} on anything but a time-series panel.
	 */
	private void checkDisplay(JsonNode display, JsonNode query, String type, String prefix) {
		JsonNode yAxis = display.path("y_axis");
		if (!yAxis.isMissingNode()) {
			if (!DashboardPanels.TIME_SERIES.equals(type) && !DashboardPanels.BAR.equals(type)) {
				throw invalid(prefix + ".display.y_axis: only time-series and bar panels have a value axis");
			}
			if (yAxis.has("min") && yAxis.has("max") && yAxis.path("min").asDouble() >= yAxis.path("max").asDouble()) {
				throw invalid(prefix + ".display.y_axis: min must be less than max");
			}
		}
		if (!DashboardPanels.PIE.equals(type)) {
			for (String option : PIE_ONLY_OPTIONS) {
				if (display.has(option)) {
					throw invalid(prefix + ".display." + option + ": only pie panels have this option");
				}
			}
		}
		if (display.has("color_scale") && !DashboardPanels.HEATMAP.equals(type)) {
			throw invalid(prefix + ".display.color_scale: only heatmap panels have a colour scale");
		}
		if (display.has("legend") && !DashboardPanels.PIE.equals(type) && !DashboardPanels.TIME_SERIES.equals(type)
			&& !DashboardPanels.BAR.equals(type)) {
			throw invalid(prefix + ".display.legend: only time-series, bar and pie panels have a legend");
		}
		if (display.has("smooth") && !DashboardPanels.TIME_SERIES.equals(type)) {
			throw invalid(prefix + ".display.smooth: only time-series panels have lines");
		}
		if (display.has("reduce") && !DashboardPanels.STAT.equals(type)) {
			throw invalid(prefix + ".display.reduce: only stat panels have a calculation");
		}
		if (display.has("series_name")) {
			if (!DashboardPanels.TIME_SERIES.equals(type) && !DashboardPanels.BAR.equals(type)) {
				throw invalid(prefix + ".display.series_name: only time-series and bar panels have series");
			}
			if (!query.path("group_by").isEmpty()) {
				throw invalid(prefix + ".display.series_name: not allowed with group_by; use value_labels to rename groups");
			}
		}
		Set<String> columns = new HashSet<>();
		query.path("metrics").forEach((metric) -> columns.add(metric.path("key").asString()));
		query.path("group_by").forEach((field) -> columns.add(field.asString()));
		for (String key : display.path("columns").propertyNames()) {
			if (!columns.contains(key)) {
				throw invalid(prefix + ".display.columns." + key + ": not a metric key or group_by field of the query");
			}
		}
	}

	/**
	 * Runs the actor plan checks of a panel query, so a kind or combination the plan refuses is caught at save time. The
	 * checks read the kind's rules and never ClickHouse.
	 *
	 * @param projectId the project the dashboard belongs to
	 * @param request   the probe request of the panel
	 * @param prefix    the path of the panel, for the error message
	 * @throws ApiException 400 {@code invalid_dashboard} naming the panel when the plan refuses the query
	 */
	private void checkActorQuery(UUID projectId, QueryRequest request, String prefix) {
		try {
			actorQueryService.checkDefinition(projectId, request);
		} catch (ApiException exception) {
			throw invalid(prefix + ".query: " + exception.getMessage());
		}
	}

	/**
	 * Turns a panel query into a request the compiler accepts: a short time range stands in for the one the viewer
	 * picks, and each filter variable stands in for a value of the shape its operator needs.
	 *
	 * @throws ApiException 400 {@code invalid_dashboard} when the query does not map onto a request
	 */
	private QueryRequest probeRequest(JsonNode query, Set<String> variableNames, String prefix) {
		ObjectNode probe = (ObjectNode) query.deepCopy();
		Instant now = clock.instant();
		probe.put("from", now.minus(PROBE_RANGE).toString());
		probe.put("to", now.toString());
		substituteVariables(probe.path("filters"), variableNames, prefix + ".query.filters");
		substituteVariables(probe.path("cohort").path("filters"), variableNames, prefix + ".query.cohort.filters");
		try {
			return jsonMapper.treeToValue(probe, QueryRequest.class);
		} catch (JacksonException exception) {
			throw invalid(prefix + ".query: not a valid query");
		}
	}

	private void substituteVariables(JsonNode filters, Set<String> variableNames, String path) {
		for (int index = 0; index < filters.size(); index++) {
			ObjectNode filter = (ObjectNode) filters.get(index);
			Matcher reference = VariableReferences.REFERENCE.matcher(filter.path("value").asString(""));
			if (!reference.matches()) {
				continue;
			}
			if (!variableNames.contains(reference.group(1))) {
				throw invalid(path + "[" + index + "]: unknown variable " + reference.group(1));
			}
			switch (filter.path("op").asString()) {
				case "in" -> {
					ArrayNode values = filter.putArray("value");
					values.add("x");
				}
				case "gt", "lt" -> filter.put("value", 0);
				default -> filter.put("value", "x");
			}
		}
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_dashboard", message);
	}
}
