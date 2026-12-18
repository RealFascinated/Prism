package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.metrics.service.MetricKindRegistry;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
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
import cc.fascinated.prism.analytics.query.dto.QueryPreviousPeriod;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.dto.SeriesValues;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryWindow;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
		ProjectView project = authorise(userId, projectId);
		return run(project, request, lookupsFor(project.getId(), List.of(request)));
	}

	/**
	 * Checks that the caller may view the project. Every query of the project runs against the project this returns.
	 *
	 * @param userId    the caller
	 * @param projectId the project from the request path
	 * @return the authorised project
	 * @throws ApiException 404 or 403 from the access check
	 */
	public ProjectView authorise(UUID userId, UUID projectId) {
		return accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW).project();
	}

	/**
	 * Reads what the queries need to know about the project in one round trip per kind of fact: the kind of every
	 * metric they name and which of their actor kinds the project enables. A batch shares one result across its items.
	 *
	 * @param projectId the authorised project
	 * @param requests  the queries about to run
	 * @return the facts, to hand to {@link #run}
	 */
	public QueryLookups lookupsFor(UUID projectId, Collection<QueryRequest> requests) {
		Set<String> metrics = new HashSet<>();
		Set<String> actorKinds = new HashSet<>();
		for (QueryRequest request : requests) {
			if (QuerySource.METRICS.wireName().equals(request.source())) {
				if (request.metric() != null) {
					metrics.add(request.metric());
				}
			} else if (!QuerySource.ACTORS.wireName().equals(request.source()) && request.actorKind() != null) {
				actorKinds.add(request.actorKind());
			}
		}
		Map<String, MetricKind> metricKinds = metrics.isEmpty() ? Map.of() : metricKindRegistry.kindsOf(projectId, metrics);
		Set<String> enabledActorKinds = actorKinds.isEmpty() ? Set.of()
			: Set.copyOf(actorKindService.resolve(projectId, actorKinds).keySet());
		return new QueryLookups(metricKinds, enabledActorKinds);
	}

	/**
	 * Runs one query of an already authorised project.
	 *
	 * @param project the project the caller was authorised for
	 * @param request the query
	 * @param lookups the facts {@link #lookupsFor} read for this query
	 * @return the same answer {@link #query} gives
	 * @throws ApiException as {@link #query}, except for the access failures
	 */
	public QueryResponse run(ProjectView project, QueryRequest request, QueryLookups lookups) {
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
			? lookups.metricKinds().get(request.metric()) : null;
		CompiledQuery compiled = compiler.compile(authorisedProjectId, source, request, metricKind,
			project.getRetentionDays());
		lookups.requireEnabledActorKind(request.actorKind());
		long startedAt = System.nanoTime();
		QueryResult<? extends QueryRow> rows = compiled.source() == QuerySource.USAGE
			? usageQueryRunner.run(compiled.sql(), compiled.parameters())
			: queryRunner.run(compiled.sql(), compiled.parameters(), compiled.serverSettings());
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		if (compiled.table()) {
			return tableResponse(compiled, rows, elapsedMs);
		}

		if (compiled.distribution()) {
			return distributionResponse(compiled, rows, elapsedMs, timestamps(compiled.fromEpoch(), compiled.toEpoch(),
				compiled.interval().seconds()));
		}
		return seriesResponse(compiled, rows, elapsedMs);
	}

	/**
	 * Shapes the rows of a time series into one series per group, or per group and metric key with {@code metrics}, in
	 * rank order. A ClickHouse row is a whole series as two arrays, which are placed by bucket without a wrapper per point;
	 * usage rows are one bucket each. Buckets before a series' first row are gaps, and a metric with no value in a bucket
	 * that has a row reads 0 when its aggregation is zero-filled and a gap otherwise. With a previous period, one array
	 * serves both: each period reads its own slice and has its own first row.
	 */
	private static QueryResponse seriesResponse(CompiledQuery compiled, QueryResult<? extends QueryRow> rows,
		long elapsedMs) {
		boolean multi = compiled.multiSeries();
		List<Aggregation> aggregations = multi ? compiled.metricAggregations() : List.of(compiled.aggregation());
		int metricCount = aggregations.size();
		boolean grouped = !compiled.groupBy().isEmpty();
		int[] groupColumns = groupColumns(compiled, rows);
		int totalGroupsColumn = grouped ? rows.column(QueryColumns.TOTAL_GROUPS) : -1;
		int[] metricColumns = new int[metricCount];
		double[] missingValues = new double[metricCount];
		double[] nullValues = new double[metricCount];
		for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
			metricColumns[metricIndex] = rows.column(multi ? QueryColumns.metricAlias(metricIndex) : QueryColumns.METRIC);
			missingValues[metricIndex] = aggregations.get(metricIndex).zeroFilled() ? 0 : Double.NaN;
			nullValues[metricIndex] = multi ? missingValues[metricIndex] : Double.NaN;
		}
		boolean usage = compiled.source() == QuerySource.USAGE;
		int bucketColumn = rows.column(usage ? QueryColumns.BUCKET : QueryColumns.BUCKETS);
		Periods periods = Periods.of(compiled);
		Map<List<String>, GroupSeries> seriesByGroup = new LinkedHashMap<>();
		if (!grouped) {
			seriesByGroup.put(List.of(), new GroupSeries(periods, missingValues));
		}
		long totalGroups = 0;
		for (QueryRow row : rows) {
			GroupSeries group = seriesByGroup.computeIfAbsent(groupKey(row, groupColumns),
				(key) -> new GroupSeries(periods, missingValues));
			if (grouped) {
				totalGroups = row.getLong(totalGroupsColumn);
			}
			if (usage) {
				int position = periods.position(row.getLong(bucketColumn));
				group.reached(periods, position);
				for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
					int column = metricColumns[metricIndex];
					group.place(metricIndex, position, row.hasValue(column) ? row.getDouble(column) : nullValues[metricIndex]);
				}
				continue;
			}
			ClickHouseRow seriesRow = (ClickHouseRow) row;
			long[] buckets = seriesRow.getLongs(bucketColumn);
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				double[] points = seriesRow.getDoubles(metricColumns[metricIndex]);
				for (int index = 0; index < buckets.length; index++) {
					group.place(metricIndex, periods.position(buckets[index]), points[index]);
				}
			}
			for (long bucket : buckets) {
				group.reached(periods, periods.position(bucket));
			}
		}

		List<QuerySeries> series = new ArrayList<>(seriesByGroup.size() * metricCount);
		List<QuerySeries> previousSeries = periods.hasPrevious() ? new ArrayList<>(seriesByGroup.size() * metricCount) : null;
		for (Map.Entry<List<String>, GroupSeries> entry : seriesByGroup.entrySet()) {
			Map<String, String> group = groupLabels(compiled, entry.getKey());
			GroupSeries groupSeries = entry.getValue();
			for (int metricIndex = 0; metricIndex < metricCount; metricIndex++) {
				String key = multi ? compiled.metricKeys().get(metricIndex) : null;
				double[] points = groupSeries.values[metricIndex];
				series.add(new QuerySeries(key, group, SeriesValues.of(points, periods.currentStart,
					periods.currentStart + periods.currentSize, groupSeries.firstCurrent(periods))));
				if (previousSeries != null) {
					previousSeries.add(new QuerySeries(key, group, SeriesValues.of(points, periods.previousStart,
						periods.previousStart + periods.previousSize, groupSeries.firstPrevious(periods))));
				}
			}
		}
		QueryPreviousPeriod previous = null;
		if (periods.hasPrevious()) {
			QueryWindow window = compiled.previous();
			previous = new QueryPreviousPeriod(Instant.ofEpochMilli(window.fromMillis()), Instant.ofEpochMilli(window.toMillis()),
				timestamps(window.fromEpoch(), window.toEpoch(), periods.step), previousSeries, null);
		}
		int groupCount = seriesByGroup.size();
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, compiled.interval().wireName(), timestamps(compiled.fromEpoch(), compiled.toEpoch(), periods.step),
			series, null, null, grouped ? totalGroups : null, grouped ? totalGroups > groupCount : null, null, null, null,
			null, null, null, null, null, null, previous);
	}

	private static List<Long> timestamps(long fromEpoch, long toEpoch, long step) {
		List<Long> timestamps = new ArrayList<>((int) Math.max(0, (toEpoch - fromEpoch + step - 1) / step));
		for (long bucket = fromEpoch; bucket < toEpoch; bucket += step) {
			timestamps.add(bucket);
		}
		return timestamps;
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
		Periods periods = Periods.of(compiled);
		for (QueryRow row : rows) {
			long position = periods.position(row.getLong(bucketColumn));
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
			elapsedMs, compiled.interval().wireName(), timestamps, null, null, null, null, null, bounds, cells, null, null, null, null, null, null, null, null);
	}

	/**
	 * The buckets one statement returns, as a grid from the start of the earlier period to the end of the later one, and
	 * where each period's buckets lie in it. The two periods may share one bucket.
	 */
	private record Periods(long gridStart, long step, int size, int currentStart, int currentSize, int previousStart,
		int previousSize) {

		private static Periods of(CompiledQuery compiled) {
			long step = compiled.interval().seconds();
			QueryWindow previous = compiled.previous();
			long gridStart = previous == null ? compiled.fromEpoch() : Math.min(compiled.fromEpoch(), previous.fromEpoch());
			long gridEnd = previous == null ? compiled.toEpoch() : Math.max(compiled.toEpoch(), previous.toEpoch());
			return new Periods(gridStart, step, count(gridStart, gridEnd, step), (int) ((compiled.fromEpoch() - gridStart) / step),
				count(compiled.fromEpoch(), compiled.toEpoch(), step),
				previous == null ? -1 : (int) ((previous.fromEpoch() - gridStart) / step),
				previous == null ? 0 : count(previous.fromEpoch(), previous.toEpoch(), step));
		}

		private static int count(long fromEpoch, long toEpoch, long step) {
			return (int) Math.max(0, (toEpoch - fromEpoch + step - 1) / step);
		}

		private boolean hasPrevious() {
			return previousStart >= 0;
		}

		/**
		 * Finds the bucket a row's timestamp falls in.
		 *
		 * @param bucket the row's bucket start in epoch seconds
		 * @return the zero-based position in the grid
		 * @throws ApiException 400 {@code invalid_query} when the row lies outside the query's range
		 */
		private int position(long bucket) {
			long bucketOffset = bucket - gridStart;
			long position = bucketOffset / step;
			if (bucketOffset < 0 || position >= size) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query",
					"The query returned data outside its time range");
			}
			return (int) position;
		}
	}

	/**
	 * The values of one series group, one array per metric over the grid, and the first bucket of each period that had a
	 * row; buckets before it are gaps. A period in which the group had no row starts at its first bucket.
	 */
	private static final class GroupSeries {

		private final double[][] values;
		private int firstCurrent = Integer.MAX_VALUE;
		private int firstPrevious = Integer.MAX_VALUE;

		private GroupSeries(Periods periods, double[] missingValues) {
			values = new double[missingValues.length][periods.size];
			for (int index = 0; index < values.length; index++) {
				Arrays.fill(values[index], missingValues[index]);
			}
		}

		private void place(int metricIndex, int position, double value) {
			values[metricIndex][position] = Double.isFinite(value) ? value : Double.NaN;
		}

		private void reached(Periods periods, int position) {
			if (position >= periods.currentStart && position < periods.currentStart + periods.currentSize) {
				firstCurrent = Math.min(firstCurrent, position);
			}
			if (periods.hasPrevious() && position >= periods.previousStart
				&& position < periods.previousStart + periods.previousSize) {
				firstPrevious = Math.min(firstPrevious, position);
			}
		}

		private int firstCurrent(Periods periods) {
			return firstCurrent == Integer.MAX_VALUE ? periods.currentStart : firstCurrent;
		}

		private int firstPrevious(Periods periods) {
			return firstPrevious == Integer.MAX_VALUE ? periods.previousStart : firstPrevious;
		}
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
		boolean comparing = compiled.previous() != null;
		int[] previousColumns = new int[metricColumns.length];
		for (int index = 0; index < previousColumns.length && comparing; index++) {
			previousColumns[index] = rows.column(QueryColumns.previousAlias(index));
		}
		List<List<Object>> tableRows = new ArrayList<>(rows.size());
		List<List<Object>> previousRows = comparing ? new ArrayList<>(rows.size()) : null;
		long totalRows = grouped ? 0 : rows.size();
		for (QueryRow row : rows) {
			tableRows.add(tableRow(row, groupColumns, metricColumns));
			if (comparing) {
				previousRows.add(tableRow(row, groupColumns, previousColumns));
			}
			if (grouped) {
				totalRows = row.getLong(totalRowsColumn);
			}
		}
		QueryPreviousPeriod previous = comparing
			? new QueryPreviousPeriod(Instant.ofEpochMilli(compiled.previous().fromMillis()),
				Instant.ofEpochMilli(compiled.previous().toMillis()), null, null, previousRows)
			: null;
		return new QueryResponse(Instant.ofEpochMilli(compiled.fromMillis()), Instant.ofEpochMilli(compiled.toMillis()),
			elapsedMs, null, null, null, columns, tableRows, totalRows, totalRows > tableRows.size(), null, null, null, null,
			null, null, null, null, null, previous);
	}

	private static List<Object> tableRow(QueryRow row, int[] groupColumns, int[] valueColumns) {
		List<Object> cells = new ArrayList<>(groupColumns.length + valueColumns.length);
		for (int column : groupColumns) {
			cells.add(row.getString(column));
		}
		for (int column : valueColumns) {
			double value = row.hasValue(column) ? row.getDouble(column) : Double.NaN;
			cells.add(Double.isFinite(value) ? value : null);
		}
		return cells;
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
