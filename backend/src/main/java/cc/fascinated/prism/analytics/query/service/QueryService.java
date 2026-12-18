package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.metrics.service.MetricKindRegistry;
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
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
	private final MetricKindRegistry metricKindRegistry;
	private final Clock clock;

	public QueryService(AccessService accessService, ActorKindService actorKindService, QueryCompiler compiler,
		QueryProperties properties, QueryRunner queryRunner, ActorQueryService actorQueryService,
		ActorPresenceService actorPresenceService, ActorRetentionService actorRetentionService,
		ActorDistributionService actorDistributionService, ActorSampleService actorSampleService,
		SegmentComparisonService segmentComparisonService, UsageQueryRunner usageQueryRunner,
		MetricKindRegistry metricKindRegistry, Clock clock) {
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
		this.metricKindRegistry = metricKindRegistry;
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
			QueryCompiler.requireSourceFields(source, request);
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
			? metricKindRegistry.find(authorisedProjectId, request.metric()) : null;
		CompiledQuery compiled = compiler.compile(authorisedProjectId, source, request, metricKind);
		requireEnabledActorKind(authorisedProjectId, request.actorKind());
		long startedAt = System.nanoTime();
		QueryResult<? extends QueryRow> rows = compiled.source() == QuerySource.USAGE
			? usageQueryRunner.run(compiled.sql(), compiled.parameters())
			: queryRunner.run(compiled.sql(), compiled.parameters(), compiled.serverSettings());
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		if (compiled.table()) {
			return tableResponse(compiled, rows, elapsedMs);
		}

		long step = compiled.interval().seconds();
		List<Long> timestamps = new ArrayList<>(bucketCount(compiled));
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

		boolean grouped = !compiled.groupBy().isEmpty();
		int[] groupColumns = groupColumns(compiled, rows);
		int totalGroupsColumn = grouped ? rows.column(QueryColumns.TOTAL_GROUPS) : -1;
		int bucketColumn = rows.column(QueryColumns.BUCKET);
		int metricColumn = rows.findColumn(QueryColumns.METRIC);
		Map<List<String>, GroupBuckets<double[]>> valuesByGroup = new LinkedHashMap<>();
		if (!grouped) {
			valuesByGroup.put(List.of(), new GroupBuckets<>(emptyBucket.clone()));
		}
		long totalGroups = 0;
		for (QueryRow row : rows) {
			GroupBuckets<double[]> buckets = valuesByGroup.computeIfAbsent(groupKey(row, groupColumns),
				(key) -> new GroupBuckets<>(emptyBucket.clone()));
			if (grouped) {
				totalGroups = row.getLong(totalGroupsColumn);
			}
			int position = bucketPosition(compiled, row.getLong(bucketColumn), timestamps.size());
			buckets.reached(position);
			buckets.values()[position] = row.hasValue(metricColumn) ? row.getDouble(metricColumn) : Double.NaN;
		}

		List<QuerySeries> series = new ArrayList<>(valuesByGroup.size());
		for (Map.Entry<List<String>, GroupBuckets<double[]>> entry : valuesByGroup.entrySet()) {
			Map<String, String> group = groupLabels(compiled, entry.getKey());
			double[] bucketValues = entry.getValue().values();
			int firstPosition = entry.getValue().firstPosition();
			List<Double> values = new ArrayList<>(bucketValues.length);
			for (int position = 0; position < bucketValues.length; position++) {
				double value = bucketValues[position];
				values.add(position < firstPosition || !Double.isFinite(value) ? null : value);
			}
			series.add(new QuerySeries(null, group, values));
		}
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps, series, null, null, grouped ? totalGroups : null,
			grouped ? totalGroups > series.size() : null, null, null, null, null, null, null, null, null, null);
	}

	/**
	 * Pivots the rows of a multi-metric time series into one series per group and metric key, groups in rank order and
	 * keys in request order. Buckets before a group's first row are gaps, and a metric with no value in a bucket that has
	 * a row reads 0 when its aggregation is zero-filled and a gap otherwise.
	 */
	private static QueryResponse multiSeriesResponse(CompiledQuery compiled, QueryResult<? extends QueryRow> rows,
		long elapsedMs, List<Long> timestamps) {
		int metricCount = compiled.metricKeys().size();
		boolean grouped = !compiled.groupBy().isEmpty();
		int[] groupColumns = groupColumns(compiled, rows);
		int totalGroupsColumn = grouped ? rows.column(QueryColumns.TOTAL_GROUPS) : -1;
		int bucketColumn = rows.column(QueryColumns.BUCKET);
		int[] metricColumns = new int[metricCount];
		double[] missingValues = new double[metricCount];
		for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
			metricColumns[metricIndex] = rows.findColumn(QueryColumns.metricAlias(metricIndex));
			missingValues[metricIndex] = compiled.metricAggregations().get(metricIndex).zeroFilled() ? 0 : Double.NaN;
		}
		Map<List<String>, GroupBuckets<double[][]>> valuesByGroup = new LinkedHashMap<>();
		if (!grouped) {
			valuesByGroup.put(List.of(), new GroupBuckets<>(emptyMetrics(compiled, timestamps.size())));
		}
		long totalGroups = 0;
		for (QueryRow row : rows) {
			GroupBuckets<double[][]> buckets = valuesByGroup.computeIfAbsent(groupKey(row, groupColumns),
				(key) -> new GroupBuckets<>(emptyMetrics(compiled, timestamps.size())));
			if (grouped) {
				totalGroups = row.getLong(totalGroupsColumn);
			}
			int position = bucketPosition(compiled, row.getLong(bucketColumn), timestamps.size());
			buckets.reached(position);
			double[][] values = buckets.values();
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				int column = metricColumns[metricIndex];
				values[metricIndex][position] = row.hasValue(column) ? row.getDouble(column) : missingValues[metricIndex];
			}
		}

		List<QuerySeries> series = new ArrayList<>(valuesByGroup.size() * metricCount);
		for (Map.Entry<List<String>, GroupBuckets<double[][]>> entry : valuesByGroup.entrySet()) {
			Map<String, String> group = groupLabels(compiled, entry.getKey());
			int firstPosition = entry.getValue().firstPosition();
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				double[] bucketValues = entry.getValue().values()[metricIndex];
				List<Double> values = new ArrayList<>(bucketValues.length);
				for (int position = 0; position < bucketValues.length; position++) {
					double value = bucketValues[position];
					values.add(position < firstPosition || !Double.isFinite(value) ? null : value);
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
	 * the upper bounds of the stored bucket before it and of its last one. Observations that were not above zero are in
	 * column 0; when every observation was, the only column spans 0 to 1. An edge a bucket index too large or small for a
	 * double would give is held at the largest or smallest finite one.
	 */
	private static QueryResponse distributionResponse(CompiledQuery compiled, QueryResult<? extends QueryRow> rows,
		long elapsedMs, List<Long> timestamps) {
		int bucketColumn = rows.column(QueryColumns.BUCKET);
		int valueBucketColumn = rows.column(QueryColumns.VALUE_BUCKET);
		int rangeStartColumn = rows.column(QueryColumns.RANGE_START);
		int rangeWidthColumn = rows.column(QueryColumns.RANGE_WIDTH);
		int metricColumn = rows.column(QueryColumns.METRIC);
		List<List<Long>> cells = new ArrayList<>(rows.size());
		long columnCount = 0;
		boolean anyPositive = false;
		long firstIndex = 0;
		long width = 1;
		for (QueryRow row : rows) {
			long position = bucketPosition(compiled, row.getLong(bucketColumn), timestamps.size());
			long column = row.getLong(valueBucketColumn);
			if (row.hasValue(rangeStartColumn)) {
				anyPositive = true;
				firstIndex = row.getLong(rangeStartColumn);
				width = row.getLong(rangeWidthColumn);
			}
			columnCount = Math.max(columnCount, column + 1);
			cells.add(List.of(position, column, row.getLong(metricColumn)));
		}
		List<Double> bounds = new ArrayList<>();
		if (columnCount > 0 && !anyPositive) {
			bounds.addAll(List.of(0.0, 1.0));
		} else {
			for (long column = 0; column <= columnCount && columnCount > 0; column++) {
				double bound = Math.pow(MetricBuckets.GAMMA, firstIndex + column * width - 1);
				bounds.add(Math.clamp(bound, Double.MIN_NORMAL, Double.MAX_VALUE));
			}
		}
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps, null, null, null, null, null, bounds, cells, null, null, null, null, null, null, null);
	}

	/**
	 * The buckets of one series group and the first bucket that had a row; buckets before it are gaps. A group that had
	 * no row starts at the first bucket.
	 *
	 * @param <T> the bucket values: one array for a single metric, one per metric otherwise
	 */
	private static final class GroupBuckets<T> {

		private final T values;
		private int firstPosition = Integer.MAX_VALUE;

		private GroupBuckets(T values) {
			this.values = values;
		}

		private T values() {
			return values;
		}

		private void reached(int position) {
			firstPosition = Math.min(firstPosition, position);
		}

		private int firstPosition() {
			return firstPosition == Integer.MAX_VALUE ? 0 : firstPosition;
		}
	}

	private static int bucketCount(CompiledQuery compiled) {
		long step = compiled.interval().seconds();
		return (int) Math.max(0, (compiled.toEpoch() - compiled.fromEpoch() + step - 1) / step);
	}

	/**
	 * Finds the bucket a row's timestamp falls in.
	 *
	 * @param compiled    the query
	 * @param bucket      the row's bucket start in epoch seconds
	 * @param bucketCount how many buckets the response has
	 * @return the zero-based bucket position
	 * @throws ApiException 400 {@code invalid_query} when the row lies outside the query's range
	 */
	private static int bucketPosition(CompiledQuery compiled, long bucket, int bucketCount) {
		long bucketOffset = bucket - compiled.fromEpoch();
		long position = bucketOffset / compiled.interval().seconds();
		if (bucketOffset < 0 || position >= bucketCount) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query",
				"The query returned data outside its time range");
		}
		return (int) position;
	}

	private static int[] groupColumns(CompiledQuery compiled, QueryResult<? extends QueryRow> rows) {
		int[] columns = new int[compiled.groupBy().size()];
		for (int index = 0; index < columns.length; index++) {
			columns[index] = rows.column(QueryColumns.groupAlias(index));
		}
		return columns;
	}

	private static List<String> groupKey(QueryRow row, int[] groupColumns) {
		if (groupColumns.length == 0) {
			return List.of();
		}
		List<String> group = new ArrayList<>(groupColumns.length);
		for (int column : groupColumns) {
			group.add(row.getString(column));
		}
		return group;
	}

	private static Map<String, String> groupLabels(CompiledQuery compiled, List<String> groupKey) {
		Map<String, String> group = LinkedHashMap.newLinkedHashMap(groupKey.size());
		for (int index = 0; index < groupKey.size(); index++) {
			group.put(compiled.groupBy().get(index), groupKey.get(index));
		}
		return group;
	}

	private static double[][] emptyMetrics(CompiledQuery compiled, int bucketCount) {
		double[][] values = new double[compiled.metricKeys().size()][bucketCount];
		for (int index = 0; index < values.length; index++) {
			Arrays.fill(values[index], compiled.metricAggregations().get(index).zeroFilled() ? 0 : Double.NaN);
		}
		return values;
	}

	private static QueryResponse tableResponse(CompiledQuery compiled, QueryResult<? extends QueryRow> rows,
		long elapsedMs) {
		List<QueryColumn> columns = new ArrayList<>(compiled.groupBy().size() + compiled.metricKeys().size());
		for (String field : compiled.groupBy()) {
			columns.add(new QueryColumn(field, ColumnType.GROUP.wireName()));
		}
		for (String key : compiled.metricKeys()) {
			columns.add(new QueryColumn(key, ColumnType.METRIC.wireName()));
		}
		boolean grouped = !compiled.groupBy().isEmpty();
		int[] groupColumns = groupColumns(compiled, rows);
		int[] metricColumns = new int[compiled.metricKeys().size()];
		for (int index = 0; index < metricColumns.length; index++) {
			metricColumns[index] = rows.findColumn(QueryColumns.metricAlias(index));
		}
		int totalRowsColumn = grouped ? rows.column(QueryColumns.TOTAL_ROWS) : -1;
		List<List<Object>> tableRows = new ArrayList<>(rows.size());
		long totalRows = grouped ? 0 : rows.size();
		for (QueryRow row : rows) {
			List<Object> cells = new ArrayList<>(columns.size());
			for (int column : groupColumns) {
				cells.add(row.getString(column));
			}
			for (int column : metricColumns) {
				double value = row.hasValue(column) ? row.getDouble(column) : Double.NaN;
				cells.add(Double.isFinite(value) ? value : null);
			}
			tableRows.add(cells);
			if (grouped) {
				totalRows = row.getLong(totalRowsColumn);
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
		Instant now = clock.instant();
		CompiledSuggestions compiled = compiler.compileValueSuggestions(authorisedProjectId, key, eventName, prefix,
			limit == null ? properties.suggestionDefaultLimit() : limit, now.minus(properties.suggestionWindow()), now,
			actorKind);
		requireEnabledActorKind(authorisedProjectId, actorKind);
		QueryResult<ClickHouseRow> rows = queryRunner.run(compiled.sql(), compiled.parameters(), Map.of());
		int suggestionColumn = rows.column(QueryColumns.SUGGESTION);
		int occurrencesColumn = rows.column(QueryColumns.OCCURRENCES);
		List<PropertyValue> values = new ArrayList<>(rows.size());
		for (ClickHouseRow row : rows) {
			values.add(new PropertyValue(row.getString(suggestionColumn), row.getLong(occurrencesColumn)));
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
