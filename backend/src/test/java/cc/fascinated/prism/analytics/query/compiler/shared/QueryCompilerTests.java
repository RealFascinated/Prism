package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.query.dto.QueryCohort;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryInner;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryOrder;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Checks the SQL fragments and bound parameters compiled for each aggregation, filter operator and table choice, plus
 * the attempts to smuggle SQL in through property names and values.
 */
class QueryCompilerTests {

	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final String FROM = "2026-03-01T00:00:00Z";
	private static final String TO = "2026-03-02T00:00:00Z";

	private static final String ACTOR = "actor";
	private static final String ACTOR_KIND_CONDITION = "actor_kind = {actorKind:String}";

	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(), TestProperties.ingest());

	private static QueryRequest request(String aggregation, String property, List<String> groupBy,
		List<QueryFilter> filters, String interval) {
		return new QueryRequest("purchase", null, aggregation, property, groupBy, filters, interval, FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryRequest simple(String aggregation, String interval) {
		return request(aggregation, null, null, null, interval);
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
	void rejectsBadRateAndMinIntervalCombinations() {
		assertInvalid(new QueryRequest("purchase", null, "rate", null, null, null, "5m", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"per is required");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "5m", FROM, TO, null, null, null, null, null, null, "1m", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"per can only be used with rate");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1m", FROM, TO, null, null, null, null, null, null, null, "5m", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"shorter than min_interval");
	}

	@Test
	void minIntervalRaisesTheAutoInterval() {
		QueryRequest raised = new QueryRequest("purchase", null, "count", null, null, null, "auto", FROM, TO, null, null, null, null, null,
			null, null, "1h", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertThat(compile(raised).interval()).isEqualTo(QueryInterval.ONE_HOUR);
		QueryRequest unchanged = new QueryRequest("purchase", null, "count", null, null, null, "auto", FROM, TO, null, null, null, null, null,
			null, null, "1s", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertThat(compile(unchanged).interval()).isEqualTo(compile(simple("count", "auto")).interval());
	}

	@Test
	void rangeIsRoundedOutwardToWholeBuckets() {
		QueryRequest request = new QueryRequest("purchase", null, "count", null, null, null, "1h", "2026-03-01T10:20:30Z",
			"2026-03-01T12:00:01Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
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
				testCase[0], testCase[1], null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));
			assertThat(compiled.interval().wireName()).isEqualTo(testCase[2]);
		}
		assertThat(compile(new QueryRequest("purchase", null, "count", null, null, null, null, FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)).interval())
			.isEqualTo(QueryInterval.TWO_MINUTES);
	}

	@Test
	void injectionThroughPropertyNamesIsRejected() {
		String[] hostile = {"region`) OR 1=1 --", "a.b", "a b", "region'", "1abc", "", "x".repeat(129), "a`b",
			"region; DROP TABLE events", "properties.region", "a\\"};
		for (String name : hostile) {
			assertInvalid(request("count", null, List.of(name), null, "1h"), "group_by");
			assertInvalid(request("sum", name, null, null, "1h"), "property");
			assertInvalid(request("count", null, null, List.of(new QueryFilter(name, "eq", "x")), "1h"), "property");
			assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, name, null, null, 10, Instant.now().minusSeconds(3600), Instant.now(), null))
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
			FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		CompiledQuery compiledEvent = compile(hostileEvent);
		assertThat(compiledEvent.sql()).doesNotContain("DROP");
		assertThat(compiledEvent.parameters()).containsEntry("eventName", "x'; DROP TABLE events; --");

		CompiledSuggestions suggestions = compiler.compileValueSuggestions(PROJECT, "region", hostile, hostile, 10,
			Instant.now().minusSeconds(3600), Instant.now(), null);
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
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", TO, FROM, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "from must be before to");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "to is required");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "in", List.of())), "1h"), "in needs a list");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "gt", "x")), "1h"), "gt and lt need a number");
		assertInvalid(request("count", null, null, List.of(new QueryFilter("a", "eq", "x".repeat(1025))), "1h"), "at most 1024");
	}

	@Test
	void capsBoundTheRangeAndTheNumberOfPoints() {
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1d", "2025-01-01T00:00:00Z",
			"2026-03-01T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "at most 400 days");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1m", "2026-03-01T00:00:00Z",
			"2026-03-03T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "more than 2000 points");
		assertThat(compile(new QueryRequest("purchase", null, "count", null, null, null, "1h", "2026-03-01T00:00:00Z",
			"2026-05-01T00:00:00Z", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)).interval()).isEqualTo(QueryInterval.ONE_HOUR);
	}

	private static QueryRequest twoStage(String outerAggregation, List<String> outerGroupBy, QueryInner inner) {
		return new QueryRequest("heartbeat", null, outerAggregation, null, outerGroupBy, null, "1h", FROM, TO, inner, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryRequest byEventName(String aggregation, List<String> groupBy, QueryFilter... filters) {
		return new QueryRequest(null, null, aggregation, null, groupBy, List.of(filters), "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	/** Copies a request and binds it to one actor kind. */
	private static QueryRequest withActorKind(QueryRequest request, String actorKind) {
		return new QueryRequest(request.eventName(), request.metric(), request.aggregation(), request.property(),
			request.groupBy(), request.filters(), request.interval(), request.from(), request.to(), request.inner(),
			request.metrics(), request.orderBy(), request.limit(), request.cohort(), request.source(), request.per(),
			request.minInterval(), request.valueBuckets(), actorKind, null, null, null, null, null, null, null, null, null, null, null, null, request.difference());
	}

	@Test
	void twoStageQueryRejectsInvalidCombinations() {
		QueryInner valid = new QueryInner(List.of("server"), "latest", "players");
		assertInvalid(twoStage("unique_actors", null, valid), "with inner, aggregation must be one of");
		assertInvalid(new QueryRequest("heartbeat", null, "sum", "players", null, null, "1h", FROM, TO, valid, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "property belongs in inner");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of(), "latest", "players")), "inner.group_by needs");
		assertInvalid(twoStage("sum", null, new QueryInner(List.of("a"), "median", null)), "inner.aggregation must be one of");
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
	void windowReachingTheHourRetentionCutsThroughIsAnsweredFromRawEvents() {
		QueryRequest request = simple("count", "1h");
		assertThat(QueryCompilers.compile(compiler, PROJECT, request, 10).fromRollup()).isTrue();
		assertThat(QueryCompilers.compile(compiler, PROJECT, request, 9).fromRollup()).isFalse();
	}

	@Test
	void likeWildcardsStayLiteralParameters() {
		String hostile = "100%_\\' OR 1=1 --";
		CompiledQuery compiled = compile(byEventName("count", null, new QueryFilter("event_name", "starts_with", hostile)));
		assertThat(compiled.sql()).doesNotContain("%").doesNotContain("LIKE").doesNotContain("OR 1=1");
		assertThat(compiled.parameters()).containsEntry("filter0", hostile);
	}

	@Test
	void exactlyOneEventSelectorIsRequired() {
		QueryFilter byName = new QueryFilter("event_name", "eq", "a");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, List.of(byName), "1h", FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "not both");
		assertInvalid(new QueryRequest(null, null, "count", null, null, List.of(new QueryFilter("region", "eq", "a")), "1h",
			FROM, TO, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "event_name or a filter");
		assertInvalid(byEventName("count", null, new QueryFilter("event_name", "gt", 3)), "do not apply to event_name");
	}

	private static QueryRequest table(List<String> groupBy, List<QueryMetric> metrics, QueryOrder order, Integer limit,
		QueryCohort cohort, List<QueryFilter> filters) {
		return new QueryRequest("first-action", null, null, null, groupBy, filters, null, FROM, TO, null, metrics, order, limit,
			cohort, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	private static QueryMetric metric(String key, String aggregation, String property) {
		return new QueryMetric(key, aggregation, property, null);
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
			cohortOnActor, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), message);
		assertInvalid(table(List.of("actor_id"), List.of(metric("n", "count", null)), null, null, null, null), message);
		assertInvalid(table(List.of(), List.of(metric("n", "latest", "actor_id")), null, null, null, null), message);
	}

	@Test
	void actorKindBindsEveryScanOfAnIdentifiedActor() {
		CompiledQuery compiled = compile(withActorKind(request("count", null, List.of("actor_id"), null, "1h"), ACTOR));
		assertThat(compiled.sql()).contains(" AND " + ACTOR_KIND_CONDITION + "\nGROUP BY bucket, group0");
		assertThat(compiled.parameters()).containsEntry("actorKind", ACTOR);
		assertThat(compiled.fromRollup()).isFalse();
	}

	@ParameterizedTest
	@MethodSource("badActorKinds")
	void rejectsBadActorKinds(QueryRequest request, String messagePart) {
		assertInvalid(request, messagePart);
	}

	static Stream<Arguments> badActorKinds() {
		QueryRequest metricQuery = new QueryRequest(null, "http.requests", "sum", null, null, null, null, FROM, TO, null, null,
			null, null, null, "metrics", null, null, null, ACTOR, null, null, null, null, null, null, null, null, null, null, null, null, null);
		return Stream.of(
			Arguments.of(withActorKind(usage("sum", "events", null), ACTOR), "actor_kind cannot be used with source usage"),
			Arguments.of(metricQuery, "actor_kind cannot be used with source metrics"),
			Arguments.of(withActorKind(simple("count", "1h"), "Player"), "actor_kind must be lowercase"),
			Arguments.of(withActorKind(simple("count", "1h"), ""), "actor_kind must be lowercase"));
	}

	@Test
	void valueSuggestionsForActorIdAreIsolatedByKind() {
		assertThatThrownBy(() -> compiler.compileValueSuggestions(PROJECT, "actor_id", null, null, 10, Instant.now().minusSeconds(3600), Instant.now(), null))
			.isInstanceOf(ApiException.class).hasMessageContaining("actor_kind is required");
		CompiledSuggestions suggestions = compiler.compileValueSuggestions(PROJECT, "actor_id", null, null, 10,
			Instant.now().minusSeconds(3600), Instant.now(), ACTOR);
		assertThat(suggestions.sql()).contains("AND actor_kind = {actorKind:String}");
		assertThat(suggestions.parameters()).containsEntry("actorKind", ACTOR);
	}

	@Test
	void rejectsBadTableQueries() {
		List<QueryMetric> one = List.of(metric("players", "unique_actors", null));
		assertInvalid(new QueryRequest("e", null, "count", null, null, null, null, FROM, TO, null, one, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null),
			"cannot be used with metrics");
		assertInvalid(table(null, List.of(), null, null, null, null), "metrics needs 1 to 8");
		List<QueryMetric> nine = new ArrayList<>();
		for (int index = 0; index < 9; index++) {
			nine.add(metric("m" + index, "count", null));
		}
		assertInvalid(table(null, nine, null, null, null, null), "metrics needs 1 to 8");
		assertInvalid(table(null, List.of(metric("a", "count", null), metric("a", "sum", null)), null, null, null, null),
			"used twice");
		assertInvalid(table(List.of("action"), List.of(metric("action", "count", null)), null, null, null, null),
			"also a group_by field");
		assertInvalid(table(null, one, new QueryOrder("missing", "desc"), null, null, null), "order_by.by");
		assertInvalid(table(null, one, null, 0, null, null), "limit must be between 1 and 50");
		assertInvalid(table(null, one, null, 51, null, null), "limit must be between 1 and 50");
	}

	@Test
	void capsFiltersIncludingCohortFilters() {
		List<QueryFilter> six = new ArrayList<>();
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
	}

	private static QueryRequest usage(String aggregation, String property, String interval) {
		return new QueryRequest(null, null, aggregation, property, null, null, interval, FROM, TO, null, null, null, null, null,
			"usage", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
	}

	@Test
	void aUsageRangeCoversTheDaysThatStartInsideItAndAcceptsADayInterval() {
		CompiledQuery compiled = compile(new QueryRequest(null, null, "sum", "events", null, null, "1d",
			"2026-03-01T10:20:30Z", "2026-03-03T00:00:01Z", null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));

		assertThat(compiled.fromEpoch()).isEqualTo(Instant.parse("2026-03-02T00:00:00Z").getEpochSecond());
		assertThat(compiled.toEpoch()).isEqualTo(Instant.parse("2026-03-04T00:00:00Z").getEpochSecond());
		assertThat(compiled.parameters().get("fromDay")).isEqualTo(LocalDate.parse("2026-03-02"));
		assertThat(compiled.parameters().get("toDay")).isEqualTo(LocalDate.parse("2026-03-04"));
	}

	@Test
	void rejectsWhatAUsageQueryCannotDo() {
		assertInvalid(usage("sum", "events", "1h"), "interval must be 1d or longer");
		assertInvalid(usage("count", "events", null), "aggregation must be sum");
		assertInvalid(usage("sum", "bytes", null), "property must be one of: events, raw_bytes, batches, rejected_events");
		assertInvalid(usage("sum", null, null), "property");
		assertInvalid(usage(null, "events", null), "aggregation or metrics");
		assertInvalid(new QueryRequest(null, null, "sum", "events", List.of("actor_id"), null, null, FROM, TO, null, null, null,
			null, null, "usage", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "group_by cannot be used");
		assertInvalid(new QueryRequest(null, null, "sum", "events", null, List.of(new QueryFilter("a", "eq", "b")), null, FROM, TO,
			null, null, null, null, null, "usage", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "filters cannot be used");
	}

	@Test
	void compilesFirstAndLastSeenAsEpochMilliseconds() {
		List<QueryMetric> metrics = List.of(metric("first", "first_seen", null), metric("last", "last_seen", null));
		CompiledQuery compiled = compile(new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null, metrics,
			null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null));

		assertThat(compiled.fromRollup()).isTrue();
		assertThat(compiled.sql()).contains("min(first_at)", "max(last_at)");
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, null, FROM, TO, null,
			List.of(metric("first", "first_seen", "amount")), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "property");
	}

	@Test
	void multiSeriesRejectsWhatOnlyATableOrASingleMetricUses() {
		QueryMetric total = new QueryMetric("total", "count", null, null);
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, "1h", FROM, TO, null, List.of(total),
			new QueryOrder("total", "desc"), null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "order_by and limit");
		assertInvalid(new QueryRequest("purchase", null, null, null, null, null, "1h", FROM, TO, null, List.of(total), null,
			5, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "order_by and limit");
		assertInvalid(new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, TO, null, List.of(total),
			null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "aggregation and property cannot be used with metrics");
	}
}
