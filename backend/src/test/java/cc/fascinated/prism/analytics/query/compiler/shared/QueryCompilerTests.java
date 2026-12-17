package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import cc.fascinated.prism.analytics.query.dto.QueryCohort;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryInner;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryOrder;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Golden tests: the exact SQL and parameters for every aggregation, filter operator and table choice, plus the
 * attempts to smuggle SQL in through property names and values.
 */
class QueryCompilerTests {

	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final String FROM = "2026-03-01T00:00:00Z";
	private static final String TO = "2026-03-02T00:00:00Z";
	private static final long FROM_EPOCH = Instant.parse(FROM).getEpochSecond();
	private static final long TO_EPOCH = Instant.parse(TO).getEpochSecond();
	private static final long FROM_MILLIS = Instant.parse(FROM).toEpochMilli();
	private static final long TO_MILLIS = Instant.parse(TO).toEpochMilli();

	private static final String RAW_SCOPE = "project_id = {projectId:UUID} AND event_name = {eventName:String} "
		+ "AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64})";
	private static final String ROLLUP_SCOPE = "project_id = {projectId:UUID} AND event_name = {eventName:String} "
		+ "AND hour >= fromUnixTimestamp64Milli({from:Int64}) AND hour < fromUnixTimestamp64Milli({to:Int64})";
	private static final String ACTOR = "actor";
	private static final String ACTOR_KIND_CONDITION = "actor_kind = {actorKind:String}";
	private static final String HOUR_BUCKET_RAW = "intDiv(toUnixTimestamp(timestamp), 3600) * 3600 AS bucket";

	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(), TestProperties.ingest());

	private static QueryRequest request(String aggregation, String property, List<String> groupBy,
		List<QueryFilter> filters, String interval) {
		return new QueryRequest("purchase", null, aggregation, property, groupBy, filters, interval, FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryRequest simple(String aggregation, String interval) {
		return request(aggregation, null, null, null, interval);
	}

	private static Map<String, Object> baseParameters() {
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", PROJECT.toString());
		parameters.put("eventName", "purchase");
		parameters.put("from", FROM_MILLIS);
		parameters.put("to", TO_MILLIS);
		return parameters;
	}

	private static String rankedSql(String stageSql, String aliases) {
		return rankedSql(stageSql, aliases, "sum");
	}

	private static String rankedSql(String stageSql, String aliases, String rankAggregation) {
		return "SELECT " + aliases + ", point.1 AS bucket, point.2 AS metric, total_groups\nFROM (\nSELECT " + aliases
			+ ", " + rankAggregation + "(metric) AS rank_value, groupArray((bucket, metric)) AS points, "
			+ "count() OVER () AS total_groups\nFROM (\n" + stageSql
			+ "\n)\nGROUP BY " + aliases + "\nORDER BY rank_value DESC NULLS LAST, " + aliases
			+ "\nLIMIT 50\n)\nARRAY JOIN points AS point\nORDER BY " + aliases + ", bucket";
	}

	private static String rollupSql(String metric) {
		return "SELECT intDiv(toUnixTimestamp(hour), 3600) * 3600 AS bucket, " + metric + " AS metric\n"
			+ "FROM events_hourly\nWHERE " + ROLLUP_SCOPE + "\nGROUP BY bucket\nORDER BY bucket";
	}

	private static String rawSql(String metric) {
		return "SELECT " + HOUR_BUCKET_RAW + ", " + metric + " AS metric\nFROM events\nWHERE " + RAW_SCOPE
			+ "\nGROUP BY bucket\nORDER BY bucket";
	}

	private CompiledQuery compile(QueryRequest request) {
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	private void assertInvalid(QueryRequest request, String messagePart) {
		assertThatThrownBy(() -> compile(request)).isInstanceOfSatisfying(ApiException.class, (exception) -> {
			assertThat(exception.getCode()).isEqualTo("invalid_query");
			assertThat(exception.getStatus().value()).isEqualTo(400);
			assertThat(exception.getMessage()).contains(messagePart);
		});
	}

	@Test
	void rateScalesTheBucketCountToThePerUnit() {
		QueryRequest perMinute = new QueryRequest("purchase", null, "rate", null, null, null, "5m", FROM, TO, null, null, null, null, null,
			null, "1m", null, null, null, null, null, null, null, null);
		CompiledQuery raw = compile(perMinute);
		assertThat(raw.fromRollup()).isFalse();
		assertThat(raw.sql()).contains("(count() * 60 / " + elapsedInBucket(300) + ") AS metric");
		QueryRequest perSecondHourly = new QueryRequest("purchase", null, "rate", null, null, null, "1h", FROM, TO, null, null, null,
			null, null, null, "1s", null, null, null, null, null, null, null, null);
		CompiledQuery rollup = compile(perSecondHourly);
		assertThat(rollup.fromRollup()).isTrue();
		assertThat(rollup.sql()).isEqualTo(rollupSql("(sum(event_count) * 1 / " + elapsedInBucket(3600) + ")"));
	}

	private static String elapsedInBucket(long stepSeconds) {
		return "least(" + stepSeconds + ", greatest(1, toInt64(toUnixTimestamp(now())) - toInt64(bucket)))";
	}

	@Test
	void rateMetricsDivideByTheExactRange() {
		QueryRequest table = new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null,
			List.of(new QueryMetric("rpm", "rate", null, "1m")), null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertThat(compile(table).sql()).contains("(count() * 60 / greatest(1, least(" + TO_EPOCH
			+ ", toInt64(toUnixTimestamp(now()))) - " + FROM_EPOCH + ")) AS m0");
	}

	@Test
	void rejectsBadRateAndMinIntervalCombinations() {
		assertInvalid(new QueryRequest("purchase", null, "rate", null, null, null, "5m", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"per is required");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "5m", FROM, TO, null, null, null, null, null, null, "1m", null, null, null, null, null, null, null, null),
			"per can only be used with rate");
		assertInvalid(new QueryRequest("purchase", null, "rate", null, null, null, "5m", FROM, TO, null, null, null, null, null, null, "2m", null, null, null, null, null, null, null, null),
			"per must be one of");
		assertInvalid(new QueryRequest("purchase", null, "rate", null, null, null, "5m", FROM, TO,
			new QueryInner(List.of("region"), "count", null), null, null, null, null, null, "1m", null, null, null, null, null, null, null, null), "inner");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "5m", FROM, TO,
			new QueryInner(List.of("region"), "rate", null), null, null, null, null, null, null, null, null, null, null, null, null, null, null), "inner.aggregation cannot be rate");
		assertInvalid(new QueryRequest("purchase", null, "rate", "amount", null, null, "5m", FROM, TO, null, null, null, null, null, null, "1m", null, null, null, null, null, null, null, null),
			"property");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1m", FROM, TO, null, null, null, null, null, null, null, "5m", null, null, null, null, null, null, null),
			"shorter than min_interval");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "auto", FROM, TO, null, null, null, null, null, null, null, "auto", null, null, null, null, null, null, null),
			"min_interval");
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null,
			List.of(new QueryMetric("rpm", "rate", null, null)), null, null, null, null, null, null, null, null, null, null, null, null, null), "metrics[0].per is required");
	}

	@Test
	void minIntervalRaisesTheAutoInterval() {
		QueryRequest raised = new QueryRequest("purchase", null, "count", null, null, null, "auto", FROM, TO, null, null, null, null, null,
			null, null, "1h", null, null, null, null, null, null, null);
		assertThat(compile(raised).interval()).isEqualTo(QueryInterval.ONE_HOUR);
		QueryRequest unchanged = new QueryRequest("purchase", null, "count", null, null, null, "auto", FROM, TO, null, null, null, null, null,
			null, null, "1s", null, null, null, null, null, null, null);
		assertThat(compile(unchanged).interval()).isEqualTo(compile(simple("count", "auto")).interval());
	}

	@Test
	void countAtHourlyIntervalReadsTheRollup() {
		CompiledQuery compiled = compile(simple("count", "1h"));
		assertThat(compiled.sql()).isEqualTo(rollupSql("sum(event_count)"));
		assertThat(compiled.parameters()).isEqualTo(baseParameters());
		assertThat(compiled.fromRollup()).isTrue();
		assertThat(compiled.interval()).isEqualTo(QueryInterval.ONE_HOUR);
		assertThat(compiled.fromEpoch()).isEqualTo(FROM_EPOCH);
		assertThat(compiled.toEpoch()).isEqualTo(TO_EPOCH);
	}

	@Test
	void rollupAggregationsUseTheRollupColumns() {
		assertThat(compile(simple("sum", "1h")).sql()).isEqualTo(rollupSql("sum(value_sum)"));
		assertThat(compile(simple("avg", "1h")).sql())
			.isEqualTo(rollupSql("if(sum(value_count) = 0, NULL, sum(value_sum) / sum(value_count))"));
		assertThat(compile(simple("min", "1h")).sql()).isEqualTo(rollupSql("min(value_min)"));
		assertThat(compile(simple("max", "1h")).sql()).isEqualTo(rollupSql("max(value_max)"));
	}

	@Test
	void dailyIntervalUsesTheRollupWithDayBuckets() {
		CompiledQuery compiled = compile(simple("count", "1d"));
		assertThat(compiled.fromRollup()).isTrue();
		assertThat(compiled.sql()).isEqualTo("SELECT intDiv(toUnixTimestamp(hour), 86400) * 86400 AS bucket, "
			+ "sum(event_count) AS metric\nFROM events_hourly\nWHERE " + ROLLUP_SCOPE + "\nGROUP BY bucket\nORDER BY bucket");
	}

	@Test
	void rawAggregationsReadTheEventsTable() {
		assertThat(compile(simple("count", "5m")).sql()).isEqualTo("SELECT intDiv(toUnixTimestamp(timestamp), 300) * 300 AS bucket, "
			+ "count() AS metric\nFROM events\nWHERE " + RAW_SCOPE + "\nGROUP BY bucket\nORDER BY bucket");
		assertThat(compile(simple("sum", "1m")).sql()).contains("ifNull(sum(value), 0) AS metric").contains("FROM events\n");
		assertThat(compile(simple("unique_actors", "1h")).sql())
			.isEqualTo(rawSql("uniqCombinedIf(actor_kind, actor_id, actor_id != '')"));
		assertThat(compile(simple("p50", "1h")).sql()).isEqualTo(rawSql("quantileExactInclusive(0.5)(value)"));
		assertThat(compile(simple("p95", "1h")).sql()).isEqualTo(rawSql("quantileExactInclusive(0.95)(value)"));
		assertThat(compile(simple("p99", "1h")).sql()).isEqualTo(rawSql("quantileExactInclusive(0.99)(value)"));
		assertThat(compile(simple("avg", "1m")).fromRollup()).isFalse();
	}

	@Test
	void propertyAggregationReadsTheNumericProperty() {
		CompiledQuery compiled = compile(request("sum", "items", null, null, "1h"));
		assertThat(compiled.fromRollup()).isFalse();
		assertThat(compiled.sql()).isEqualTo(rawSql("sum(accurateCastOrNull(properties.`items`, 'Float64'))"));
		assertThat(compile(request("avg", "items", null, null, "1h")).sql())
			.isEqualTo(rawSql("avg(accurateCastOrNull(properties.`items`, 'Float64'))"));
		assertThat(compile(request("p99", "items", null, null, "1h")).sql())
			.isEqualTo(rawSql("quantileExactInclusive(0.99)(accurateCastOrNull(properties.`items`, 'Float64'))"));
	}

	@Test
	void filtersAndGroupsForceTheRawTable() {
		List<QueryFilter> filter = List.of(new QueryFilter("region", "eq", "eu"));
		assertThat(compile(request("count", null, null, filter, "1h")).fromRollup()).isFalse();
		assertThat(compile(request("count", null, List.of("region"), null, "1h")).fromRollup()).isFalse();
	}

	@Test
	void everyFilterOperatorCompilesToAParameterisedCondition() {
		String text = "toString(properties.`region`)";
		Map<String, QueryFilter> filters = new LinkedHashMap<>();
		filters.put(text + " = {filter0:String}", new QueryFilter("region", "eq", "eu"));
		filters.put(text + " != {filter0:String}", new QueryFilter("region", "neq", "eu"));
		filters.put(text + " IN ({filter0_0:String}, {filter0_1:String})",
			new QueryFilter("region", "in", List.of("eu", "us")));
		filters.put("positionUTF8(" + text + ", {filter0:String}) > 0",
			new QueryFilter("region", "contains", "eu"));
		filters.put("accurateCastOrNull(properties.`items`, 'Float64') > {filter0:Float64}",
			new QueryFilter("items", "gt", 3));
		filters.put("accurateCastOrNull(properties.`items`, 'Float64') < {filter0:Float64}",
			new QueryFilter("items", "lt", 3.5));
		for (Map.Entry<String, QueryFilter> entry : filters.entrySet()) {
			CompiledQuery compiled = compile(request("count", null, null, List.of(entry.getValue()), "1h"));
			assertThat(compiled.sql()).isEqualTo("SELECT " + HOUR_BUCKET_RAW + ", count() AS metric\nFROM events\nWHERE "
				+ RAW_SCOPE + " AND " + entry.getKey() + "\nGROUP BY bucket\nORDER BY bucket");
		}
	}

	@Test
	void filterValuesAreBoundAsParameters() {
		Map<String, Object> expected = baseParameters();
		expected.put("filter0", "eu");
		assertThat(compile(request("count", null, null, List.of(new QueryFilter("region", "eq", "eu")), "1h")).parameters())
			.isEqualTo(expected);

		expected = baseParameters();
		expected.put("filter0_0", "eu");
		expected.put("filter0_1", "3");
		expected.put("filter0_2", "true");
		assertThat(compile(request("count", null, null,
			List.of(new QueryFilter("region", "in", List.of("eu", 3.0, true))), "1h")).parameters()).isEqualTo(expected);

		expected = baseParameters();
		expected.put("filter0", 3.5);
		assertThat(compile(request("count", null, null, List.of(new QueryFilter("items", "gt", 3.5)), "1h")).parameters())
			.isEqualTo(expected);
	}

	@Test
	void aGroupedQueryReadsTheTableOnceAndRanksTheGroupsFromTheSameAggregation() {
		QueryRequest request = request("count", null, List.of("region"),
			List.of(new QueryFilter("plan", "eq", "pro")), "1h");
		String where = RAW_SCOPE + " AND toString(properties.`plan`) = {filter0:String}";
		assertThat(compile(request).sql()).isEqualTo(rankedSql("SELECT " + HOUR_BUCKET_RAW
			+ ", toString(properties.`region`) AS group0, count() AS metric\nFROM events\nWHERE "
			+ where + "\nGROUP BY bucket, group0", "group0"));
	}

	@Test
	void multipleGroupsRankTogetherAndMayUseTheActorColumn() {
		CompiledQuery compiled = compile(withActorKind(request("sum", null, List.of("region", "actor_id"), null, "1d"), ACTOR));
		assertThat(compiled.groupBy()).containsExactly("region", "actor_id");
		assertThat(compiled.sql()).isEqualTo(rankedSql("SELECT intDiv(toUnixTimestamp(timestamp), 86400) * 86400 AS bucket, "
			+ "toString(properties.`region`) AS group0, actor_id AS group1, ifNull(sum(value), 0) AS metric"
			+ "\nFROM events\nWHERE " + RAW_SCOPE + " AND " + ACTOR_KIND_CONDITION + "\nGROUP BY bucket, group0, group1",
			"group0, group1"));
	}

	@Test
	void rangeIsRoundedOutwardToWholeBuckets() {
		QueryRequest request = new QueryRequest("purchase", null, "count", null, null, null, "1h", "2026-03-01T10:20:30Z",
			"2026-03-01T12:00:01Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		CompiledQuery compiled = compile(request);
		assertThat(compiled.fromEpoch()).isEqualTo(Instant.parse("2026-03-01T10:00:00Z").getEpochSecond());
		assertThat(compiled.toEpoch()).isEqualTo(Instant.parse("2026-03-01T13:00:00Z").getEpochSecond());
		assertThat(compiled.fromRollup()).isTrue();
	}

	@Test
	void autoIntervalFollowsTheRange() {
		String[][] cases = {
			{"2026-03-01T00:00:00Z", "2026-03-01T00:15:00Z", "1s"},
			{"2026-03-01T00:00:00Z", "2026-03-01T01:00:00Z", "5s"},
			{"2026-03-01T00:00:00Z", "2026-03-01T06:00:00Z", "30s"},
			{"2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z", "2m"},
			{"2026-03-01T00:00:00Z", "2026-03-08T00:00:00Z", "15m"},
			{"2026-03-01T00:00:00Z", "2026-03-31T00:00:00Z", "1h"},
			{"2026-03-01T00:00:00Z", "2026-05-30T00:00:00Z", "3h"},
			{"2026-03-01T00:00:00Z", "2027-03-01T00:00:00Z", "12h"}};
		for (String[] testCase : cases) {
			CompiledQuery compiled = compile(new QueryRequest("purchase", null, "count", null, null, null, "auto",
				testCase[0], testCase[1], null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
			assertThat(compiled.interval().wireName()).isEqualTo(testCase[2]);
		}
		assertThat(compile(new QueryRequest("purchase", null, "count", null, null, null, null, FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)).interval())
			.isEqualTo(QueryInterval.TWO_MINUTES);
	}

	@Test
	void autoNeverExceedsTheBucketCapAndSecondBucketsReadRawEvents() {
		for (String[] range : new String[][] {{"2026-03-01T00:00:00Z", "2026-03-01T00:00:01Z"},
			{"2026-03-01T00:00:00Z", "2026-03-01T00:11:59Z"}, {"2026-03-01T00:00:00Z", "2026-03-01T00:30:00Z"},
			{"2026-01-01T00:00:00Z", "2026-02-12T00:00:00Z"}}) {
			CompiledQuery compiled = compile(new QueryRequest("purchase", null, "count", null, null, null, "auto", range[0],
				range[1], null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
			assertThat((compiled.toEpoch() - compiled.fromEpoch()) / compiled.interval().seconds()).isLessThanOrEqualTo(2000);
		}
		CompiledQuery seconds = compile(new QueryRequest("purchase", null, "count", null, null, null, "5s",
			"2026-03-01T00:00:00Z", "2026-03-01T01:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
		assertThat(seconds.fromRollup()).isFalse();
		assertThat(seconds.sql()).contains("intDiv(toUnixTimestamp(timestamp), 5) * 5");
	}

	@Test
	void valueSuggestionsGoldenSql() {
		Instant since = Instant.parse("2026-03-01T00:00:00Z");
		CompiledSuggestions all = compiler.compileValueSuggestions(PROJECT, "region", null, null, 50, since, null);
		assertThat(all.sql()).isEqualTo("SELECT toString(properties.`region`) AS suggestion, count() AS occurrences\n"
			+ "FROM events\nWHERE project_id = {projectId:UUID} AND timestamp >= toDateTime({from:Int64}, 'UTC') "
			+ "AND toString(properties.`region`) != ''\nGROUP BY suggestion\n"
			+ "ORDER BY occurrences DESC, suggestion ASC\nLIMIT {limit:UInt32}");
		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("projectId", PROJECT.toString());
		expected.put("from", since.getEpochSecond());
		expected.put("limit", 50);
		assertThat(all.parameters()).isEqualTo(expected);

		CompiledSuggestions narrowed = compiler.compileValueSuggestions(PROJECT, "region", "purchase", "e%_", 10, since, null);
		assertThat(narrowed.sql()).contains("AND event_name = {eventName:String} AND toString(properties.`region`) != '' "
			+ "AND startsWith(lowerUTF8(toString(properties.`region`)), lowerUTF8({prefix:String}))");
		assertThat(narrowed.parameters()).containsEntry("prefix", "e%_").containsEntry("eventName", "purchase")
			.containsEntry("limit", 10);
	}

	@Test
	void injectionThroughPropertyNamesIsRejected() {
		String[] hostile = {"region`) OR 1=1 --", "a.b", "a b", "region'", "1abc", "", "x".repeat(129), "a`b",
			"region; DROP TABLE events", "properties.region", "a\\"};
		for (String name : hostile) {
			assertInvalid(request("count", null, List.of(name), null, "1h"), "group_by");
			assertInvalid(request("sum", name, null, null, "1h"), "property");
			assertInvalid(request("count", null, null, List.of(new QueryFilter(name, "eq", "x")), "1h"), "property");
			assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, name, null, null, 10, Instant.now(), null))
				.isInstanceOf(ApiException.class);
		}
	}

	@Test
	void injectionThroughValuesStaysOutOfTheSql() {
		String hostile = "' OR 1=1; DROP TABLE events; --";
		CompiledQuery compiled = compile(request("count", null, null, List.of(
			new QueryFilter("region", "eq", hostile),
			new QueryFilter("region", "in", List.of(hostile, "x")),
			new QueryFilter("region", "contains", hostile)), "1h"));
		assertThat(compiled.sql()).doesNotContain("DROP").doesNotContain("OR 1=1").doesNotContain("'' ");
		assertThat(compiled.parameters()).containsEntry("filter0", hostile).containsEntry("filter1_0", hostile)
			.containsEntry("filter2", hostile);

		QueryRequest hostileEvent = new QueryRequest("x'; DROP TABLE events; --", null, "count", null, null, null, "1h",
			FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		CompiledQuery compiledEvent = compile(hostileEvent);
		assertThat(compiledEvent.sql()).doesNotContain("DROP");
		assertThat(compiledEvent.parameters()).containsEntry("eventName", "x'; DROP TABLE events; --");

		CompiledSuggestions suggestions = compiler.compileValueSuggestions(PROJECT, "region", hostile, hostile, 10,
			Instant.now(), null);
		assertThat(suggestions.sql()).doesNotContain("DROP");
		assertThat(suggestions.parameters()).containsEntry("prefix", hostile);
	}

	@Test
	void projectIdAlwaysComesFromTheCaller() {
		UUID other = UUID.randomUUID();
		assertThat(QueryCompilers.compile(compiler, other, simple("count", "1h")).parameters()).containsEntry("projectId",
			other.toString());
	}

	@Test
	void badQueriesAreInvalidQuery() {
		assertInvalid(simple("median", "1h"), "aggregation must be one of");
		assertInvalid(simple("count", "7h"), "interval must be one of");
		assertInvalid(simple(null, "1h"), "aggregation");
		assertInvalid(new QueryRequest(null, null, "count", null, null, null, "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "event_name");
		assertInvalid(new QueryRequest(" ", null, "count", null, null, null, "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "event_name");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", "yesterday", TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "from");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "to is required");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", TO, FROM, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "from must be before to");
		assertInvalid(request("count", "items", null, null, "1h"), "property can only be used with");
		assertInvalid(request("count", null, List.of("a", "b", "c", "d"), null, "1h"), "at most 3");
		assertInvalid(request("count", null, List.of("a", "a"), null, "1h"), "repeated");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "like", "x")), "1h"), "op must be one of");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "in", List.of())), "1h"), "in needs a list");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "in", "x")), "1h"), "in needs a list");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "gt", "x")), "1h"), "gt and lt need a number");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "eq", List.of("x"))), "1h"), "filter values");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "eq", "x".repeat(1025))), "1h"), "at most 1024");
	}

	@Test
	void capsBoundTheRangeAndTheNumberOfPoints() {
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1d", "2025-01-01T00:00:00Z",
			"2026-03-01T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "at most 400 days");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1m", "2026-03-01T00:00:00Z",
			"2026-03-03T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "more than 2000 points");
		assertThat(compile(new QueryRequest("purchase", null, "count", null, null, null, "1h", "2026-03-01T00:00:00Z",
			"2026-05-01T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)).interval()).isEqualTo(QueryInterval.ONE_HOUR);
		assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, "region", null, null, 101, Instant.now(), null))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, "region", null, null, 0, Instant.now(), null))
			.isInstanceOf(ApiException.class);
	}

	private static QueryRequest twoStage(String outerAggregation, List<String> outerGroupBy, QueryInner inner) {
		return new QueryRequest("heartbeat", null, outerAggregation, null, outerGroupBy, null, "1h", FROM, TO, inner, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryRequest byEventName(String aggregation, List<String> groupBy, QueryFilter... filters) {
		return new QueryRequest(null, null, aggregation, null, groupBy, List.of(filters), "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	/** Copies a request and binds it to one actor kind. */
	private static QueryRequest withActorKind(QueryRequest request, String actorKind) {
		return new QueryRequest(request.eventName(), request.metric(), request.aggregation(), request.property(),
			request.groupBy(), request.filters(), request.interval(), request.from(), request.to(), request.inner(),
			request.metrics(), request.orderBy(), request.limit(), request.cohort(), request.source(), request.per(),
			request.minInterval(), request.valueBuckets(), actorKind, null, null, null, null, null);
	}

	private static final String LATEST_PLAYERS = "argMaxIf(accurateCastOrNull(properties.`players`, 'Float64'), "
		+ "(timestamp, received_at, cityHash64(toString(accurateCastOrNull(properties.`players`, 'Float64')))), "
		+ "isNotNull(accurateCastOrNull(properties.`players`, 'Float64')))";

	@Test
	void latestTakesTheNewestEventWithATieBreak() {
		String tieBreak = "(timestamp, received_at, cityHash64(toString(value)))";
		assertThat(compile(simple("latest", "1h")).sql())
			.isEqualTo(rawSql("argMaxIf(value, " + tieBreak + ", isNotNull(value))"));
		assertThat(compile(request("latest", "players", null, null, "1h")).sql()).isEqualTo(rawSql(LATEST_PLAYERS));
		assertThat(compile(simple("latest", "1d")).fromRollup()).isFalse();
	}

	@Test
	void uniquePropertyCountsDistinctTextValues() {
		String text = "toString(properties.`server`)";
		CompiledQuery compiled = compile(request("unique", "server", null, null, "1h"));
		assertThat(compiled.sql()).isEqualTo(rawSql("uniqCombinedIf(" + text + ", " + text + " != '')"));
		assertThat(compiled.aggregation().zeroFilled()).isTrue();
		assertInvalid(simple("unique", "1h"), "unique needs a property");
		assertInvalid(request("unique", "bad key", null, null, "1h"), "property");
	}

	@Test
	void twoStageQueryCompilesToASubquery() {
		QueryRequest request = twoStage("sum", null, new QueryInner(List.of("server"), "latest", "players"));
		CompiledQuery compiled = compile(request);
		String scope = "project_id = {projectId:UUID} AND event_name = {eventName:String} "
			+ "AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64})";
		assertThat(compiled.sql()).isEqualTo("SELECT bucket, ifNull(sum(inner_metric), 0) AS metric\nFROM (\n"
			+ "SELECT " + HOUR_BUCKET_RAW + ", toString(properties.`server`) AS inner0, " + LATEST_PLAYERS
			+ " AS inner_metric\nFROM events\nWHERE " + scope + "\nGROUP BY bucket, inner0\n)\n"
			+ "GROUP BY bucket\nORDER BY bucket");
		assertThat(compiled.fromRollup()).isFalse();
		assertThat(compiled.serverSettings()).containsEntry("max_rows_to_group_by", "1000000")
			.containsEntry("group_by_overflow_mode", "throw");
		assertThat(compiled.aggregation()).isEqualTo(Aggregation.SUM);
	}

	@Test
	void twoStageQueryKeepsOuterGroupsAndTheGroupCap() {
		QueryRequest request = withActorKind(
			twoStage("avg", List.of("region"), new QueryInner(List.of("actor_id", "event_name"), "count", null)), ACTOR);
		String scope = "project_id = {projectId:UUID} AND event_name = {eventName:String} "
			+ "AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64})";
		String region = "toString(properties.`region`)";
		assertThat(compile(request).sql()).isEqualTo(rankedSql("SELECT bucket, group0, avg(inner_metric) AS metric\nFROM (\nSELECT " + HOUR_BUCKET_RAW + ", " + region
			+ " AS group0, actor_id AS inner0, event_name AS inner1, count() AS inner_metric\n"
			+ "FROM events\nWHERE " + scope + " AND " + ACTOR_KIND_CONDITION + "\nGROUP BY bucket, group0, inner0, inner1\n)\nGROUP BY bucket, group0",
			"group0", "max"));
		assertThat(compile(withActorKind(twoStage("p50", null, new QueryInner(List.of("actor_id"), "max", "playtime")), ACTOR)).sql())
			.contains("quantileExactInclusive(0.5)(inner_metric) AS metric").contains("max(accurateCastOrNull(properties.`playtime`, 'Float64')) AS inner_metric");
	}

	@Test
	void twoStageQueryRejectsInvalidCombinations() {
		QueryInner valid = new QueryInner(List.of("server"), "latest", "players");
		assertInvalid(twoStage("unique_actors", null, valid), "with inner, aggregation must be one of");
		assertInvalid(twoStage("latest", null, valid), "with inner, aggregation must be one of");
		assertInvalid(new QueryRequest("heartbeat", null, "sum", "players", null, null, "1h", FROM, TO, valid, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "property belongs in inner");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of(), "latest", "players")), "inner.group_by needs");
		assertInvalid(twoStage("sum", null, new QueryInner(null, "latest", "players")), "inner.group_by needs");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a", "b", "c", "d"), "count", null)), "inner.group_by can have at most 3");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a", "a"), "count", null)), "repeated");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("bad key"), "count", null)), "inner.group_by");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a"), "median", null)), "inner.aggregation must be one of");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a"), "count", "players")), "inner.property can only be used with");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a"), "sum", "bad`key")), "inner.property");
		assertInvalid(twoStage("sum", List.of("bad key"), valid), "group_by");
	}

	@Test
	void rollupRoutingFollowsWhatTheRollupStores() {
		QueryFilter byName = new QueryFilter("event_name", "in", List.of("a", "b"));
		QueryFilter byRegion = new QueryFilter("region", "eq", "eu");
		assertThat(compile(byEventName("count", List.of("event_name"), byName)).fromRollup()).isTrue();
		assertThat(compile(byEventName("sum", null, byName)).fromRollup()).isTrue();
		assertThat(compile(request("avg", null, List.of("event_name"), null, "1d")).fromRollup()).isTrue();
		assertThat(compile(byEventName("count", List.of("event_name", "region"), byName)).fromRollup()).isFalse();
		assertThat(compile(withActorKind(byEventName("count", List.of("actor_id"), byName), ACTOR)).fromRollup()).isFalse();
		assertThat(compile(withActorKind(byEventName("count", null, byName), ACTOR)).fromRollup()).isFalse();
		assertThat(compile(byEventName("count", null, byName, byRegion)).fromRollup()).isFalse();
		assertThat(compile(byEventName("unique_actors", List.of("event_name"), byName)).fromRollup()).isFalse();
		assertThat(compile(byEventName("p95", List.of("event_name"), byName)).fromRollup()).isFalse();
		assertThat(compile(request("sum", "items", List.of("event_name"), null, "1h")).fromRollup()).isFalse();
		assertThat(compile(request("count", null, List.of("event_name"), null, "30m")).fromRollup()).isFalse();
	}

	@Test
	void aRollupGroupedQueryRanksGroupsByTheirPlottedMetric() {
		CompiledQuery compiled = compile(byEventName("avg", List.of("event_name"),
			new QueryFilter("event_name", "in", List.of("a", "b"))));
		assertThat(compiled.sql()).contains("FROM events_hourly").doesNotContain("FROM events\n")
			.contains("if(sum(value_count) = 0, NULL, sum(value_sum) / sum(value_count)) AS metric\n")
			.contains("max(metric) AS rank_value")
			.contains("ORDER BY rank_value DESC NULLS LAST, group0\nLIMIT 50");
		assertThat(compiled.groupBy()).containsExactly("event_name");
	}

	@Test
	void everyEventsQueryReadsTheEventsTableOnce() {
		QueryRequest[] requests = {
			request("count", null, List.of("region"), null, "1h"),
			withActorKind(request("sum", null, List.of("region", "actor_id"), null, "1d"), ACTOR),
			withActorKind(twoStage("avg", List.of("region"), new QueryInner(List.of("actor_id"), "count", null)), ACTOR),
			request("count", null, List.of("event_name"), null, "1h")};
		for (QueryRequest request : requests) {
			String sql = compile(request).sql();
			assertThat(sql.split("FROM events", -1)).as(sql).hasSize(2);
		}
	}

	@Test
	void eventNameFiltersReplaceTheExactEventName() {
		CompiledQuery compiled = compile(byEventName("count", null, new QueryFilter("event_name", "starts_with", "shop-")));
		assertThat(compiled.sql()).isEqualTo("SELECT intDiv(toUnixTimestamp(hour), 3600) * 3600 AS bucket, "
			+ "sum(event_count) AS metric\nFROM events_hourly\nWHERE "
			+ "project_id = {projectId:UUID} AND hour >= fromUnixTimestamp64Milli({from:Int64}) "
			+ "AND hour < fromUnixTimestamp64Milli({to:Int64}) AND startsWith(event_name, {filter0:String})\n"
			+ "GROUP BY bucket\nORDER BY bucket");
		assertThat(compiled.fromRollup()).isTrue();
		Map<String, Object> expected = new LinkedHashMap<>();
		expected.put("projectId", PROJECT.toString());
		expected.put("from", FROM_MILLIS);
		expected.put("to", TO_MILLIS);
		expected.put("filter0", "shop-");
		assertThat(compiled.parameters()).isEqualTo(expected);
	}

	@Test
	void stringOperatorsCompileOnEventNamesPropertiesAndActors() {
		Map<String, QueryFilter> filters = new LinkedHashMap<>();
		filters.put("startsWith(event_name, {filter0:String})", new QueryFilter("event_name", "starts_with", "a"));
		filters.put("endsWith(event_name, {filter0:String})", new QueryFilter("event_name", "ends_with", "-denied"));
		filters.put("positionUTF8(event_name, {filter0:String}) > 0", new QueryFilter("event_name", "contains", "den"));
		filters.put("event_name IN ({filter0_0:String}, {filter0_1:String})", new QueryFilter("event_name", "in", List.of("a", "b")));
		filters.put("startsWith(toString(properties.`region`), {filter0:String})", new QueryFilter("region", "starts_with", "eu"));
		filters.put("endsWith(actor_id, {filter0:String})", new QueryFilter("actor_id", "ends_with", "-1"));
		for (Map.Entry<String, QueryFilter> entry : filters.entrySet()) {
			QueryRequest request = entry.getValue().property().equals("event_name") ? byEventName("count", null, entry.getValue())
				: withActorKind(request("count", null, null, List.of(entry.getValue()), "1h"), ACTOR);
			assertThat(compile(request).sql()).contains(" AND " + entry.getKey() + "\nGROUP BY");
		}
	}

	@Test
	void likeWildcardsStayLiteralParameters() {
		String hostile = "100%_\\' OR 1=1 --";
		CompiledQuery compiled = compile(byEventName("count", null, new QueryFilter("event_name", "starts_with", hostile),
			new QueryFilter("event_name", "ends_with", "%"), new QueryFilter("event_name", "contains", "_")));
		assertThat(compiled.sql()).doesNotContain("%").doesNotContain("LIKE").doesNotContain("OR 1=1");
		assertThat(compiled.parameters()).containsEntry("filter0", hostile).containsEntry("filter1", "%")
			.containsEntry("filter2", "_");
	}

	@Test
	void eventNameCanBeGroupedAndStillScopedByExactName() {
		CompiledQuery compiled = compile(byEventName("count", List.of("event_name"),
			new QueryFilter("event_name", "ends_with", "-denied")));
		String where = "project_id = {projectId:UUID} AND hour >= fromUnixTimestamp64Milli({from:Int64}) "
			+ "AND hour < fromUnixTimestamp64Milli({to:Int64}) AND endsWith(event_name, {filter0:String})";
		assertThat(compiled.fromRollup()).isTrue();
		assertThat(compiled.sql()).isEqualTo(rankedSql("SELECT intDiv(toUnixTimestamp(hour), 3600) * 3600 AS bucket, "
			+ "event_name AS group0, sum(event_count) AS metric\nFROM events_hourly\nWHERE "
			+ where + "\nGROUP BY bucket, group0", "group0"));
		assertThat(compile(request("count", null, List.of("event_name"), null, "1h")).sql())
			.contains("event_name AS group0");
	}

	@Test
	void exactlyOneEventSelectorIsRequired() {
		QueryFilter byName = new QueryFilter("event_name", "eq", "a");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, List.of(byName), "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "not both");
		assertInvalid(new QueryRequest(null, null, "count", null, null, null, "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "event_name or a filter");
		assertInvalid(new QueryRequest(null, null, "count", null, null, List.of(new QueryFilter("region", "eq", "a")), "1h",
			FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "event_name or a filter");
		assertInvalid(byEventName("count", null, new QueryFilter("event_name", "gt", 3)), "do not apply to event_name");
	}

	@Test
	void oddPropertyKeysAreRejectedForTheNewFeatures() {
		String[] hostile = {"a`b", "a b", "x') OR 1=1 --", "a.b", "1abc"};
		for (String name : hostile) {
			assertInvalid(request("latest", name, null, null, "1h"), "property");
			assertInvalid(request("unique", name, null, null, "1h"), "property");
			assertInvalid(request("count", null, null, List.of(new QueryFilter(name, "starts_with", "x")), "1h"), "property");
			assertInvalid(twoStage("sum", null, new QueryInner(List.of(name), "count", null)), "inner.group_by");
			assertInvalid(twoStage("sum", null, new QueryInner(List.of("a"), "latest", name)), "inner.property");
		}
	}
	private static QueryRequest table(List<String> groupBy, List<QueryMetric> metrics, QueryOrder order, Integer limit,
		QueryCohort cohort, List<QueryFilter> filters) {
		return new QueryRequest("first-action", null, null, null, groupBy, filters, null, FROM, TO, null, metrics, order, limit,
			cohort, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryMetric metric(String key, String aggregation, String property) {
		return new QueryMetric(key, aggregation, property, null);
	}

	private static final String TABLE_SCOPE = "project_id = {projectId:UUID} AND event_name = {eventName:String} "
		+ "AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64})";
	private static final String COHORT_WHERE = "project_id = {projectId:UUID} AND event_name = {cohortEventName:String} "
		+ "AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64}) "
		+ "AND actor_id != '' AND toString(properties.`milestone_full_history`) = {cohortFilter0:String}";

	@Test
	void compilesATableWithCohortShareOrderAndLimit() {
		QueryRequest request = table(List.of("action"),
			List.of(metric("players", "unique_actors", null), metric("reached", "share_of_cohort", null),
				metric("median", "p50", "playtime")),
			new QueryOrder("players", "desc"), 15,
			new QueryCohort("player-quit", List.of(new QueryFilter("milestone_full_history", "eq", true))), null);
		CompiledQuery compiled = compile(request);

		assertThat(compiled.table()).isTrue();
		assertThat(compiled.fromRollup()).isFalse();
		assertThat(compiled.interval()).isNull();
		assertThat(compiled.metricKeys()).containsExactly("players", "reached", "median");
		assertThat(compiled.limit()).isEqualTo(15);
		assertThat(compiled.sql()).isEqualTo("WITH (SELECT uniqExact(actor_kind, actor_id) FROM events WHERE " + COHORT_WHERE
			+ ") AS cohort_size\n"
			+ "SELECT toString(properties.`action`) AS group0, uniqCombinedIf(actor_kind, actor_id, actor_id != '') AS m0, "
			+ "if(cohort_size = 0, NULL, 100 * uniqExactIf(actor_kind, actor_id, actor_id != '') / cohort_size) AS m1, "
			+ "quantileExactInclusive(0.5)(accurateCastOrNull(properties.`playtime`, 'Float64')) AS m2, count() OVER () AS total_rows\n"
			+ "FROM events\nWHERE " + TABLE_SCOPE + " AND (actor_kind, actor_id) IN (SELECT actor_kind, actor_id FROM events WHERE " + COHORT_WHERE
			+ " GROUP BY actor_kind, actor_id)\nGROUP BY group0\nORDER BY m0 DESC NULLS LAST, group0\nLIMIT {limit:UInt32}");
		Map<String, Object> expected = baseParameters();
		expected.put("eventName", "first-action");
		expected.put("cohortEventName", "player-quit");
		expected.put("cohortFilter0", "true");
		expected.put("limit", 15);
		assertThat(compiled.parameters()).containsAllEntriesOf(expected);
		assertThat(compiled.serverSettings()).containsEntry("max_rows_to_group_by", "1000000");
	}

	@Test
	void tableUsesTheExactRangeAndNoBuckets() {
		CompiledQuery compiled = compile(table(List.of(), List.of(metric("events", "count", null)), null, null, null, null));
		assertThat(compiled.fromEpoch()).isEqualTo(FROM_EPOCH);
		assertThat(compiled.toEpoch()).isEqualTo(TO_EPOCH);
		assertThat(compiled.sql()).doesNotContain("bucket", "events_hourly", "GROUP BY", "OVER");
		assertThat(compiled.sql()).contains("ORDER BY m0 DESC NULLS LAST\nLIMIT {limit:UInt32}");
		assertThat(compiled.parameters()).containsEntry("limit", 50);

		QueryRequest odd = new QueryRequest("first-action", null, null, null, null, null, null, "2026-03-01T10:20:30Z", TO, null,
			List.of(metric("events", "count", null)), null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertThat(compile(odd).fromEpoch()).isEqualTo(Instant.parse("2026-03-01T10:20:30Z").getEpochSecond());
	}

	@Test
	void shareOfCohortWithoutACohortUsesAllActorsInRange() {
		CompiledQuery compiled = compile(
			table(List.of("action"), List.of(metric("reached", "share_of_cohort", null)), null, null, null, null));
		assertThat(compiled.sql()).startsWith("WITH (SELECT uniqExactIf(actor_kind, actor_id, actor_id != '') FROM events WHERE "
			+ "project_id = {projectId:UUID} AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < "
			+ "fromUnixTimestamp64Milli({to:Int64})) AS cohort_size\n");
	}

	@Test
	void ordersByAGroupFieldAndKeepsGroupsAsTieBreaker() {
		CompiledQuery compiled = compile(table(List.of("action", "region"), List.of(metric("n", "count", null)),
			new QueryOrder("region", "asc"), null, null, null));
		assertThat(compiled.sql()).contains("ORDER BY group1 ASC NULLS LAST, group0\n");
	}

	@Test
	void earliestMirrorsLatest() {
		CompiledQuery compiled = compile(request("earliest", "amount", null, null, "1h"));
		assertThat(compiled.sql()).contains("argMinIf(accurateCastOrNull(properties.`amount`, 'Float64'), (timestamp, "
			+ "received_at, cityHash64(toString(accurateCastOrNull(properties.`amount`, 'Float64')))), "
			+ "isNotNull(accurateCastOrNull(properties.`amount`, 'Float64')))");
	}

	@Test
	void cohortAlsoRestrictsATimeSeriesAndSkipsTheRollup() {
		QueryRequest request = new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, TO, null, null, null,
			null, new QueryCohort("signup", null), null, null, null, null, null, null, null, null, null, null);
		CompiledQuery compiled = compile(request);
		assertThat(compiled.fromRollup()).isFalse();
		assertThat(compiled.sql()).contains("(actor_kind, actor_id) IN (SELECT actor_kind, actor_id FROM events WHERE ");
	}

	@Test
	void everyExplicitActorIdNeedsAnActorKind() {
		String message = "actor_kind is required when actor_id is used";
		QueryCohort cohortOnActor = new QueryCohort("signup", List.of(new QueryFilter("actor_id", "eq", "u1")));
		assertInvalid(request("count", null, List.of("actor_id"), null, "1h"), message);
		assertInvalid(request("count", null, null, List.of(new QueryFilter("actor_id", "eq", "u1")), "1h"), message);
		assertInvalid(request("latest", "actor_id", null, null, "1h"), message);
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("actor_id"), "count", null)), message);
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("region"), "max", "actor_id")), message);
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, TO, null, null, null, null,
			cohortOnActor, null, null, null, null, null, null, null, null, null, null), message);
		assertInvalid(table(List.of("actor_id"), List.of(metric("n", "count", null)), null, null, null, null), message);
		assertInvalid(table(List.of(), List.of(metric("n", "latest", "actor_id")), null, null, null, null), message);
	}

	@Test
	void actorKindBindsEveryScanOfAnIdentifiedActor() {
		CompiledQuery compiled = compile(withActorKind(request("count", null, List.of("actor_id"), null, "1h"), ACTOR));
		assertThat(compiled.sql()).contains(" AND " + ACTOR_KIND_CONDITION + "\nGROUP BY bucket, group0");
		assertThat(compiled.parameters()).containsEntry("actorKind", ACTOR);
		assertThat(compiled.fromRollup()).isFalse();

		CompiledQuery filtered = compile(withActorKind(simple("count", "1h"), ACTOR));
		assertThat(filtered.sql()).contains(" AND " + ACTOR_KIND_CONDITION + "\nGROUP BY bucket");
	}

	@Test
	void actorKindIsRejectedOnUsageAndMetrics() {
		assertInvalid(withActorKind(usage("sum", "events", null), ACTOR), "actor_kind cannot be used with source usage");
		QueryRequest metricQuery = new QueryRequest(null, "http.requests", "sum", null, null, null, null, FROM, TO, null, null,
			null, null, null, "metrics", null, null, null, ACTOR, null, null, null, null, null);
		assertInvalid(metricQuery, "actor_kind cannot be used with source metrics");
	}

	@Test
	void malformedActorKindsAreRejected() {
		assertInvalid(withActorKind(simple("count", "1h"), "Player"), "actor_kind must be lowercase");
		assertInvalid(withActorKind(simple("count", "1h"), ""), "actor_kind must be lowercase");
	}

	@Test
	void valueSuggestionsForActorIdAreIsolatedByKind() {
		assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, "actor_id", null, null, 10, Instant.now(), null))
			.isInstanceOf(ApiException.class).hasMessageContaining("actor_kind is required");
		CompiledSuggestions suggestions = compiler.compileValueSuggestions(PROJECT, "actor_id", null, null, 10,
			Instant.now(), ACTOR);
		assertThat(suggestions.sql()).contains("AND actor_kind = {actorKind:String}");
		assertThat(suggestions.parameters()).containsEntry("actorKind", ACTOR);
	}

	@Test
	void rejectsBadTableQueries() {
		List<QueryMetric> one = List.of(metric("players", "unique_actors", null));
		assertInvalid(new QueryRequest("e", null, "count", null, null, null, null, FROM, TO, null, one, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"cannot be used with metrics");
		assertInvalid(new QueryRequest("e", null, null, "x", null, null, null, FROM, TO, null, one, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"cannot be used with metrics");
		assertInvalid(new QueryRequest("e", null, null, null, null, null, null, FROM, TO, null, one, null, null, null, null, null, "1h", null, null, null, null, null, null, null),
			"min_interval cannot be used");
		assertInvalid(new QueryRequest("e", null, null, null, null, null, null, FROM, TO, new QueryInner(List.of("a"), "count", null),
			one, null, null, null, null, null, null, null, null, null, null, null, null, null), "inner cannot be used");
		assertInvalid(table(null, List.of(), null, null, null, null), "metrics needs 1 to 8");
		List<QueryMetric> nine = new java.util.ArrayList<>();
		for (int index = 0; index < 9; index++) {
			nine.add(metric("m" + index, "count", null));
		}
		assertInvalid(table(null, nine, null, null, null, null), "metrics needs 1 to 8");
		assertInvalid(table(null, List.of(metric("a", "count", null), metric("a", "sum", null)), null, null, null, null),
			"used twice");
		assertInvalid(table(null, List.of(metric("Bad Key", "count", null)), null, null, null, null), "metrics[0].key");
		assertInvalid(table(List.of("action"), List.of(metric("action", "count", null)), null, null, null, null),
			"also a group_by field");
		assertInvalid(table(null, List.of(metric("a", "nope", null)), null, null, null, null), "metrics[0].aggregation");
		assertInvalid(table(null, List.of(metric("a", "count", "x")), null, null, null, null), "metrics[0].property");
		assertInvalid(table(null, one, new QueryOrder("missing", "desc"), null, null, null), "order_by.by");
		assertInvalid(table(null, one, new QueryOrder("players", "sideways"), null, null, null), "order_by.direction");
		assertInvalid(table(null, one, null, 0, null, null), "limit must be between 1 and 50");
		assertInvalid(table(null, one, null, 51, null, null), "limit must be between 1 and 50");
		assertInvalid(new QueryRequest("e", null, "count", null, null, null, "1h", FROM, TO, null, null,
			new QueryOrder("x", null), null, null, null, null, null, null, null, null, null, null, null, null), "order_by and limit need metrics");
		assertInvalid(request("share_of_cohort", null, null, null, "1h"), "only available as a metric");
		assertInvalid(new QueryRequest("e", null, null, null, null, null, "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"aggregation or metrics is required");
	}

	@Test
	void capsFiltersIncludingCohortFilters() {
		List<QueryFilter> six = new java.util.ArrayList<>();
		for (int index = 0; index < 6; index++) {
			six.add(new QueryFilter("p" + index, "eq", "x"));
		}
		QueryRequest request = table(null, List.of(metric("n", "count", null)), null, null, new QueryCohort("quit", six),
			six);
		assertInvalid(request, "together");
	}

	@Test
	void rejectsABadCohort() {
		List<QueryMetric> one = List.of(metric("n", "count", null));
		assertInvalid(table(null, one, null, null, new QueryCohort(null, null), null), "cohort.event_name");
		assertInvalid(table(null, one, null, null, new QueryCohort("quit",
			List.of(new QueryFilter("event_name", "eq", "x"))), null), "cohort.filters");
		assertInvalid(table(null, one, null, null, new QueryCohort("quit",
			List.of(new QueryFilter("bad key; --", "eq", "x"))), null), "property");
	}

	private static QueryRequest usage(String aggregation, String property, String interval) {
		return new QueryRequest(null, null, aggregation, property, null, null, interval, FROM, TO, null, null, null, null, null,
			"usage", null, null, null, null, null, null, null, null, null);
	}

	@Test
	void compilesAUsageTimeSeriesToParameterisedPostgresSql() {
		CompiledQuery compiled = compile(usage("sum", "raw_bytes", null));

		assertThat(compiled.sql()).isEqualTo("SELECT (day - DATE '1970-01-01')::bigint * 86400 AS bucket, "
			+ "COALESCE(SUM(raw_bytes), 0) AS metric\n"
			+ "FROM project_usage WHERE project_id = :projectId AND day >= :fromDay AND day < :toDay\n"
			+ "GROUP BY day\nORDER BY day");
		assertThat(compiled.parameters()).containsExactly(Map.entry("projectId", PROJECT),
			Map.entry("fromDay", LocalDate.parse("2026-03-01")), Map.entry("toDay", LocalDate.parse("2026-03-02")));
		assertThat(compiled.source()).isEqualTo(QuerySource.USAGE);
		assertThat(compiled.interval()).isEqualTo(QueryInterval.ONE_DAY);
		assertThat(compiled.fromEpoch()).isEqualTo(FROM_EPOCH);
		assertThat(compiled.toEpoch()).isEqualTo(TO_EPOCH);
	}

	@Test
	void aUsageRangeCoversTheDaysThatStartInsideItAndAcceptsADayInterval() {
		CompiledQuery compiled = compile(new QueryRequest(null, null, "sum", "events", null, null, "1d",
			"2026-03-01T10:20:30Z", "2026-03-03T00:00:01Z", null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null));

		assertThat(compiled.fromEpoch()).isEqualTo(Instant.parse("2026-03-02T00:00:00Z").getEpochSecond());
		assertThat(compiled.toEpoch()).isEqualTo(Instant.parse("2026-03-04T00:00:00Z").getEpochSecond());
		assertThat(compiled.parameters().get("fromDay")).isEqualTo(LocalDate.parse("2026-03-02"));
		assertThat(compiled.parameters().get("toDay")).isEqualTo(LocalDate.parse("2026-03-04"));
	}

	@Test
	void compilesAUsageTableWithOneColumnPerMetric() {
		CompiledQuery compiled = compile(new QueryRequest(null, null, null, null, null, null, null, FROM, TO, null,
			List.of(metric("received", "sum", "raw_bytes"), metric("sent", "sum", "batches")), null, null, null, "usage", null, null, null, null, null, null, null, null, null));

		assertThat(compiled.sql()).isEqualTo("SELECT COALESCE(SUM(raw_bytes), 0) AS m0, COALESCE(SUM(batches), 0) AS m1\n"
			+ "FROM project_usage WHERE project_id = :projectId AND day >= :fromDay AND day < :toDay");
		assertThat(compiled.table()).isTrue();
		assertThat(compiled.metricKeys()).containsExactly("received", "sent");
		assertThat(compiled.interval()).isNull();
	}

	@Test
	void rejectsWhatAUsageQueryCannotDo() {
		assertInvalid(usage("sum", "events", "1h"), "interval must be 1d or longer");
		assertInvalid(usage("count", "events", null), "aggregation must be sum");
		assertInvalid(usage("sum", "bytes", null), "property must be one of: events, raw_bytes, batches, rejected_events");
		assertInvalid(usage("sum", null, null), "property");
		assertInvalid(usage(null, "events", null), "aggregation or metrics");
		assertInvalid(new QueryRequest("x", null, "sum", "events", null, null, null, FROM, TO, null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null),
			"event_name cannot be used with source usage");
		assertInvalid(new QueryRequest(null, null, "sum", "events", List.of("actor_id"), null, null, FROM, TO, null, null, null,
			null, null, "usage", null, null, null, null, null, null, null, null, null), "group_by cannot be used");
		assertInvalid(new QueryRequest(null, null, "sum", "events", null, List.of(new QueryFilter("a", "eq", "b")), null, FROM, TO,
			null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null), "filters cannot be used");
		assertInvalid(new QueryRequest(null, null, "sum", "events", null, null, null, FROM, TO, null, null, null, null, null,
			"warehouse", null, null, null, null, null, null, null, null, null), "source must be one of: events, usage");
	}

	@Test
	void appliesTheRangeAndBucketLimitsToUsageQueries() {
		assertInvalid(new QueryRequest(null, null, "sum", "events", null, null, null, "2024-01-01T00:00:00Z", TO, null, null, null,
			null, null, "usage", null, null, null, null, null, null, null, null, null), "at most 400 days");
		assertInvalid(new QueryRequest(null, null, "sum", "events", null, null, null, TO, FROM, null, null, null, null, null,
			"usage", null, null, null, null, null, null, null, null, null), "from must be before to");
		CompiledQuery longest = compile(new QueryRequest(null, null, "sum", "events", null, null, null, "2025-02-01T00:00:00Z", TO,
			null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null));
		assertThat(longest.interval()).isEqualTo(QueryInterval.ONE_DAY);
	}

	@Test
	void compilesFirstAndLastSeenAsEpochMilliseconds() {
		List<QueryMetric> metrics = List.of(metric("first", "first_seen", null), metric("last", "last_seen", null));
		CompiledQuery compiled = compile(new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null, metrics,
			null, null, null, null, null, null, null, null, null, null, null, null, null));

		assertThat(compiled.sql()).contains("if(count() = 0, NULL, toUnixTimestamp64Milli(min(timestamp))) AS m0",
			"if(count() = 0, NULL, toUnixTimestamp64Milli(max(timestamp))) AS m1");
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null,
			List.of(metric("first", "first_seen", "amount")), null, null, null, null, null, null, null, null, null, null, null, null, null), "property");
	}

	private static QueryRequest multiSeries(List<String> groupBy, QueryMetric... metrics) {
		return new QueryRequest("purchase", null, null, null, groupBy, null, "1h", FROM, TO, null, List.of(metrics), null,
			null, null, null, null, null, null, null, null, null, null, null, null);
	}

	@Test
	void metricsWithAnIntervalCompileToOneRowPerBucketWithAColumnPerMetric() {
		CompiledQuery compiled = compile(multiSeries(null, new QueryMetric("revenue", "sum", "amount", null),
			new QueryMetric("p95_amount", "p95", "amount", null)));

		assertThat(compiled.sql()).isEqualTo("SELECT " + HOUR_BUCKET_RAW
			+ ", sum(accurateCastOrNull(properties.`amount`, 'Float64')) AS m0, "
			+ "quantileExactInclusive(0.95)(accurateCastOrNull(properties.`amount`, 'Float64')) AS m1\nFROM events\nWHERE "
			+ RAW_SCOPE + "\nGROUP BY bucket\nORDER BY bucket");
		assertThat(compiled.multiSeries()).isTrue();
		assertThat(compiled.table()).isFalse();
		assertThat(compiled.metricKeys()).containsExactly("revenue", "p95_amount");
		assertThat(compiled.metricAggregations()).containsExactly(Aggregation.SUM, Aggregation.P95);
		assertThat(compiled.parameters()).isEqualTo(baseParameters());
	}

	@Test
	void groupedMultiSeriesRanksGroupsByTheFirstMetric() {
		CompiledQuery compiled = compile(multiSeries(List.of("region"), new QueryMetric("orders", "count", null, null),
			new QueryMetric("slowest", "max", "amount", null)));

		assertThat(compiled.sql()).isEqualTo("SELECT group0, point.1 AS bucket, point.2 AS m0, point.3 AS m1, total_groups\n"
			+ "FROM (\nSELECT group0, sum(m0) AS rank_value, groupArray((bucket, m0, m1)) AS points, "
			+ "count() OVER () AS total_groups\nFROM (\nSELECT " + HOUR_BUCKET_RAW
			+ ", toString(properties.`region`) AS group0, count() AS m0, "
			+ "max(accurateCastOrNull(properties.`amount`, 'Float64')) AS m1\nFROM events\nWHERE " + RAW_SCOPE
			+ "\nGROUP BY bucket, group0\n)\nGROUP BY group0\nORDER BY rank_value DESC NULLS LAST, group0\nLIMIT 50\n)\n"
			+ "ARRAY JOIN points AS point\nORDER BY group0, bucket");
	}

	@Test
	void multiSeriesRejectsWhatOnlyATableOrASingleMetricUses() {
		QueryMetric total = new QueryMetric("total", "count", null, null);
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, "1h", FROM, TO, null, List.of(total),
			new QueryOrder("total", "desc"), null, null, null, null, null, null, null, null, null, null, null, null), "order_by and limit");
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, "1h", FROM, TO, null, List.of(total), null,
			5, null, null, null, null, null, null, null, null, null, null, null), "order_by and limit");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, TO, null, List.of(total),
			null, null, null, null, null, null, null, null, null, null, null, null, null), "aggregation and property cannot be used with metrics");
		assertInvalid(multiSeries(null, new QueryMetric("share", "share_of_cohort", null, null)), "share_of_cohort");
		assertInvalid(multiSeries(null, total, total), "used twice");
	}
}
