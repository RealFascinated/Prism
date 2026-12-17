package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.metrics.service.MetricKindLookup;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.query.compiler.shared.CompiledQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.CompiledSuggestions;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryColumns;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.QuerySource;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.PropertyValue;
import cc.fascinated.prism.analytics.query.dto.PropertyValuesResponse;
import cc.fascinated.prism.analytics.query.compiler.shared.ColumnType;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Runs queries for a project's viewers. Access is checked first and the project id used in SQL is the one the check
 * returns, so a caller can only ever read the project they were authorised for. Archived projects are readable.
 */
@Service
public class QueryService {

	private final AccessService accessService;
	private final ActorKindService actorKindService;
	private final QueryCompiler compiler;
	private final QueryProperties properties;
	private final QueryRunner queryRunner;
	private final ActorQueryService actorQueryService;
	private final ActorPresenceService actorPresenceService;
	private final ActorRetentionService actorRetentionService;
	private final ActorDistributionService actorDistributionService;
	private final ActorSampleService actorSampleService;
	private final SegmentComparisonService segmentComparisonService;
	private final UsageQueryRunner usageQueryRunner;
	private final MetricKindLookup metricKindLookup;
	private final Clock clock;

	public QueryService(AccessService accessService, ActorKindService actorKindService, QueryCompiler compiler,
		QueryProperties properties, QueryRunner queryRunner, ActorQueryService actorQueryService,
		ActorPresenceService actorPresenceService, ActorRetentionService actorRetentionService,
		ActorDistributionService actorDistributionService, ActorSampleService actorSampleService,
		SegmentComparisonService segmentComparisonService, UsageQueryRunner usageQueryRunner,
		MetricKindLookup metricKindLookup, Clock clock) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.compiler = compiler;
		this.properties = properties;
		this.queryRunner = queryRunner;
		this.actorQueryService = actorQueryService;
		this.actorPresenceService = actorPresenceService;
		this.actorRetentionService = actorRetentionService;
		this.actorDistributionService = actorDistributionService;
		this.actorSampleService = actorSampleService;
		this.segmentComparisonService = segmentComparisonService;
		this.usageQueryRunner = usageQueryRunner;
		this.metricKindLookup = metricKindLookup;
		this.clock = clock;
	}

	/**
	 * Runs a structured query and shapes the rows as aligned time series, or as a table for a query with metrics.
	 * Buckets before a series' first row are gaps (null), not zeros (a series with no rows at all stays zero-filled), so a range that starts before the data does not
	 * drag averages down; zero-filled buckets after the first row stay 0.
	 *
	 * @param userId    the caller
	 * @param projectId the project to query
	 * @param request   the query
	 * @return the buckets and one series per group, or the columns and rows of a table
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad query, 400
	 * {@code aggregation_not_supported_for_kind} when a metric's kind cannot be reduced that way, 503
	 * {@code query_unavailable} when the database cannot answer it
	 */
	public QueryResponse query(UUID userId, UUID projectId, QueryRequest request) {
		ProjectRow project = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW).project();
		UUID authorisedProjectId = project.getId();
		QuerySource source = QuerySource.of(request.source());
		if (request.presence() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("presence is available with the actors source only");
		}
		if (request.cohortMatrix() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("cohort_matrix is available with the actors source only");
		}
		if (request.distribution() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("distribution is available with the actors source only");
		}
		if (request.distribution() != null && request.cohortMatrix() != null) {
			throw QueryErrors.invalid("distribution cannot be combined with cohort_matrix");
		}
		if (request.sample() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("sample is available with the actors source only");
		}
		if (request.sample() != null && (request.distribution() != null || request.cohortMatrix() != null)) {
			throw QueryErrors.invalid("sample cannot be combined with distribution or cohort_matrix");
		}
		if (request.segment() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("segment is available with the actors source only");
		}
		if (request.segment() != null && (request.presence() != null || ActorDistributionService.handles(request)
			|| ActorSampleService.handles(request) || ActorRetentionService.handles(request))) {
			throw QueryErrors.invalid("segment is available with daily and cohort actor metrics only");
		}
		if (request.segmentComparison() != null && source != QuerySource.ACTORS) {
			throw QueryErrors.invalid("segment_comparison is available with the actors source only");
		}
		if (source == QuerySource.ACTORS) {
			if (SegmentComparisonService.handles(request)) {
				return segmentComparisonService.query(authorisedProjectId, project, request);
			}
			if (request.presence() != null) {
				return actorPresenceService.query(authorisedProjectId, project, request);
			}
			if (ActorDistributionService.handles(request)) {
				return actorDistributionService.query(authorisedProjectId, project, request);
			}
			if (ActorSampleService.handles(request)) {
				return actorSampleService.query(authorisedProjectId, project, request);
			}
			return ActorRetentionService.handles(request)
				? actorRetentionService.query(authorisedProjectId, project, request)
				: actorQueryService.query(authorisedProjectId, project, request);
		}
		MetricKind metricKind = source == QuerySource.METRICS && request.metric() != null
			? metricKindLookup.find(authorisedProjectId, request.metric()) : null;
		CompiledQuery compiled = compiler.compile(authorisedProjectId, source, request, metricKind);
		requireEnabledActorKind(authorisedProjectId, request.actorKind());
		long startedAt = System.nanoTime();
		List<QueryRow> rows = compiled.source() == QuerySource.USAGE
			? usageQueryRunner.run(compiled.sql(), compiled.parameters())
			: queryRunner.run(compiled.sql(), compiled.parameters(), compiled.serverSettings()).stream()
				.<QueryRow>map(ClickHouseRow::new).toList();
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		if (compiled.table()) {
			return tableResponse(compiled, rows, elapsedMs);
		}

		long step = compiled.interval().seconds();
		List<Long> timestamps = new ArrayList<>();
		for (long bucket = compiled.fromEpoch(); bucket < compiled.toEpoch(); bucket += step) {
			timestamps.add(bucket);
		}
		if (compiled.distribution()) {
			return distributionResponse(compiled, rows, elapsedMs, timestamps);
		}
		if (compiled.multiSeries()) {
			return multiSeriesResponse(compiled, rows, elapsedMs, timestamps);
		}
		double[] emptyBucket = new double[timestamps.size()];
		Arrays.fill(emptyBucket, compiled.aggregation().zeroFilled() ? 0 : Double.NaN);

		Map<List<String>, double[]> valuesByGroup = new LinkedHashMap<>();
		Map<List<String>, Integer> firstPositionByGroup = new HashMap<>();
		long totalGroups = 0;
		if (compiled.groupBy().isEmpty()) {
			valuesByGroup.put(List.of(), emptyBucket.clone());
		}
		for (QueryRow row : rows) {
			List<String> group = new ArrayList<>();
			for (int index = 0; index < compiled.groupBy().size(); index++) {
				group.add(row.getString(QueryColumns.groupAlias(index)));
			}
			double[] values = valuesByGroup.computeIfAbsent(group, (key) -> emptyBucket.clone());
			if (!compiled.groupBy().isEmpty()) {
				totalGroups = row.getLong(QueryColumns.TOTAL_GROUPS);
			}
			long bucketOffset = row.getLong(QueryColumns.BUCKET) - compiled.fromEpoch();
			int position = (int) (bucketOffset / step);
			if (bucketOffset < 0 || position >= values.length) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query",
					"The query returned data outside its time range");
			}
			firstPositionByGroup.merge(group, position, Math::min);
			values[position] = row.hasValue(QueryColumns.METRIC) ? row.getDouble(QueryColumns.METRIC) : Double.NaN;
		}

		List<QuerySeries> series = new ArrayList<>();
		for (Map.Entry<List<String>, double[]> entry : valuesByGroup.entrySet()) {
			Map<String, String> group = new LinkedHashMap<>();
			for (int index = 0; index < compiled.groupBy().size(); index++) {
				group.put(compiled.groupBy().get(index), entry.getKey().get(index));
			}
			double[] bucketValues = entry.getValue();
			int firstPosition = firstPositionByGroup.getOrDefault(entry.getKey(), 0);
			List<Double> values = new ArrayList<>(bucketValues.length);
			for (int position = 0; position < bucketValues.length; position++) {
				double value = bucketValues[position];
				values.add(position < firstPosition || Double.isNaN(value) ? null : value);
			}
			series.add(new QuerySeries(null, group, values));
		}
		boolean grouped = !compiled.groupBy().isEmpty();
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps, series, null, null, grouped ? totalGroups : null,
			grouped ? totalGroups > series.size() : null, null, null, null, null, null, null, null, null, null);
	}

	/**
	 * Pivots the rows of a multi-metric time series into one series per group and metric key, groups in rank order and
	 * keys in request order. Buckets before a group's first row are gaps, and a metric with no value in a bucket that has
	 * a row reads 0 when its aggregation is zero-filled and a gap otherwise.
	 */
	private static QueryResponse multiSeriesResponse(CompiledQuery compiled, List<QueryRow> rows, long elapsedMs,
		List<Long> timestamps) {
		long step = compiled.interval().seconds();
		int metricCount = compiled.metricKeys().size();
		boolean grouped = !compiled.groupBy().isEmpty();
		Map<List<String>, double[][]> valuesByGroup = new LinkedHashMap<>();
		Map<List<String>, Integer> firstPositionByGroup = new HashMap<>();
		if (!grouped) {
			valuesByGroup.put(List.of(), emptyMetrics(compiled, timestamps.size()));
		}
		long totalGroups = 0;
		for (QueryRow row : rows) {
			List<String> group = new ArrayList<>();
			for (int index = 0; index < compiled.groupBy().size(); index++) {
				group.add(row.getString(QueryColumns.groupAlias(index)));
			}
			double[][] values = valuesByGroup.computeIfAbsent(group, (key) -> emptyMetrics(compiled, timestamps.size()));
			if (grouped) {
				totalGroups = row.getLong(QueryColumns.TOTAL_GROUPS);
			}
			long bucketOffset = row.getLong(QueryColumns.BUCKET) - compiled.fromEpoch();
			int position = (int) (bucketOffset / step);
			if (bucketOffset < 0 || position >= timestamps.size()) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query",
					"The query returned data outside its time range");
			}
			firstPositionByGroup.merge(group, position, Math::min);
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				String column = QueryColumns.metricAlias(metricIndex);
				if (row.hasValue(column)) {
					values[metricIndex][position] = row.getDouble(column);
				} else {
					values[metricIndex][position] = compiled.metricAggregations().get(metricIndex).zeroFilled() ? 0
						: Double.NaN;
				}
			}
		}

		List<QuerySeries> series = new ArrayList<>();
		for (Map.Entry<List<String>, double[][]> entry : valuesByGroup.entrySet()) {
			Map<String, String> group = new LinkedHashMap<>();
			for (int index = 0; index < compiled.groupBy().size(); index++) {
				group.put(compiled.groupBy().get(index), entry.getKey().get(index));
			}
			int firstPosition = firstPositionByGroup.getOrDefault(entry.getKey(), 0);
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				double[] bucketValues = entry.getValue()[metricIndex];
				List<Double> values = new ArrayList<>(bucketValues.length);
				for (int position = 0; position < bucketValues.length; position++) {
					double value = bucketValues[position];
					values.add(position < firstPosition || Double.isNaN(value) ? null : value);
				}
				series.add(new QuerySeries(compiled.metricKeys().get(metricIndex), group, values));
			}
		}
		long groupCount = grouped ? totalGroups : series.size() / metricCount;
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps, series, null, null, grouped ? groupCount : null,
			grouped ? groupCount > series.size() / metricCount : null, null, null, null, null, null, null, null, null, null);
	}

	/**
	 * Shapes the rows of a distribution query as sparse cells plus the edges of the value columns. Column {@code c}
	 * covers the stored log buckets {@code first + c * width} up to {@code first + (c + 1) * width - 1}, so its edges are
	 * the upper bounds of the stored bucket before it and of its last one.
	 */
	private static QueryResponse distributionResponse(CompiledQuery compiled, List<QueryRow> rows, long elapsedMs,
		List<Long> timestamps) {
		long step = compiled.interval().seconds();
		List<List<Long>> cells = new ArrayList<>();
		long columnCount = 0;
		long firstIndex = 0;
		long width = 1;
		for (QueryRow row : rows) {
			long bucketOffset = row.getLong(QueryColumns.BUCKET) - compiled.fromEpoch();
			long position = bucketOffset / step;
			if (bucketOffset < 0 || position >= timestamps.size()) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query",
					"The query returned data outside its time range");
			}
			long column = row.getLong(QueryColumns.VALUE_BUCKET);
			firstIndex = row.getLong(QueryColumns.RANGE_START);
			width = row.getLong(QueryColumns.RANGE_WIDTH);
			columnCount = Math.max(columnCount, column + 1);
			cells.add(List.of(position, column, row.getLong(QueryColumns.METRIC)));
		}
		List<Double> bounds = new ArrayList<>();
		if (columnCount > 0) {
			for (long column = 0; column <= columnCount; column++) {
				bounds.add(Math.pow(MetricBuckets.GAMMA, firstIndex + column * width - 1));
			}
		}
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps, null, null, null, null, null, bounds, cells, null, null, null, null, null, null, null);
	}

	private static double[][] emptyMetrics(CompiledQuery compiled, int bucketCount) {
		double[][] values = new double[compiled.metricKeys().size()][bucketCount];
		for (int index = 0; index < values.length; index++) {
			Arrays.fill(values[index], compiled.metricAggregations().get(index).zeroFilled() ? 0 : Double.NaN);
		}
		return values;
	}

	private static QueryResponse tableResponse(CompiledQuery compiled, List<QueryRow> rows, long elapsedMs) {
		List<QueryColumn> columns = new ArrayList<>();
		for (String field : compiled.groupBy()) {
			columns.add(new QueryColumn(field, ColumnType.GROUP.wireName()));
		}
		for (String key : compiled.metricKeys()) {
			columns.add(new QueryColumn(key, ColumnType.METRIC.wireName()));
		}
		List<List<Object>> tableRows = new ArrayList<>();
		long totalRows = compiled.groupBy().isEmpty() ? rows.size() : 0;
		for (QueryRow row : rows) {
			List<Object> cells = new ArrayList<>();
			for (int index = 0; index < compiled.groupBy().size(); index++) {
				cells.add(row.getString(QueryColumns.groupAlias(index)));
			}
			for (int index = 0; index < compiled.metricKeys().size(); index++) {
				String column = QueryColumns.metricAlias(index);
				double value = row.hasValue(column) ? row.getDouble(column) : Double.NaN;
				cells.add(Double.isFinite(value) ? value : null);
			}
			tableRows.add(cells);
			if (!compiled.groupBy().isEmpty()) {
				totalRows = row.getLong(QueryColumns.TOTAL_ROWS);
			}
		}
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, null, null, null, columns, tableRows, totalRows, totalRows > tableRows.size(), null, null, null, null, null, null, null, null, null);
	}

	/**
	 * Lists the values a property had on the project's recent events, for filter and variable dropdowns.
	 *
	 * @param userId    the caller
	 * @param projectId the project
	 * @param key       the property name, or {@code actor_id}
	 * @param eventName only look at this event; {@code null} for all
	 * @param prefix    only values starting with this text; {@code null} for any
	 * @param limit     most values to return
	 * @param actorKind only look at actors of this kind; required when the key is {@code actor_id}
	 * @return the values, most frequent first
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad key, prefix, limit or
	 * kind, 400 {@code unknown_actor_kind} when the project does not enable the kind, 503 {@code query_unavailable}
	 * when ClickHouse cannot answer
	 */
	public PropertyValuesResponse propertyValues(UUID userId, UUID projectId, String key, String eventName,
		String prefix, Integer limit, String actorKind) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		CompiledSuggestions compiled = compiler.compileValueSuggestions(authorisedProjectId, key, eventName, prefix,
			limit == null ? properties.suggestionDefaultLimit() : limit, clock.instant().minus(properties.suggestionWindow()),
			actorKind);
		requireEnabledActorKind(authorisedProjectId, actorKind);
		List<PropertyValue> values = new ArrayList<>();
		for (GenericRecord row : queryRunner.run(compiled.sql(), compiled.parameters(), Map.of())) {
			values.add(new PropertyValue(row.getString(QueryColumns.SUGGESTION), row.getLong(QueryColumns.OCCURRENCES)));
		}
		return new PropertyValuesResponse(values);
	}

	/**
	 * Checks that the project enables the actor kind a query names. Runs after the query compiled, so a malformed kind is
	 * reported as such first; a kind the project does not enable is rejected rather than answered with no rows.
	 *
	 * @param projectId the authorised project
	 * @param actorKind the kind from the request, or {@code null} when it names none
	 * @throws ApiException 400 {@code unknown_actor_kind} when the project does not enable the kind
	 */
	private void requireEnabledActorKind(UUID projectId, String actorKind) {
		if (actorKind != null && !actorKindService.resolve(projectId, List.of(actorKind)).containsKey(actorKind)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "actor_kind is not enabled for this project");
		}
	}
}
