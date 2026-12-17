package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ActorQueryCompilerTests {

	private static final UUID PROJECT = UUID.fromString("5f1e0000-0000-4000-8000-00000000000a");
	private static final String KIND = "visitor";
	private static final int RETENTION_DAYS = 1825;
	private static final LocalDate FIRST = LocalDate.parse("2026-01-01");
	private static final Duration LATENESS = Duration.ofDays(7);
	private static final Instant WATERMARK = Instant.parse("2026-02-01T00:00:00Z");

	@Test
	void rejectsMixedFamiliesAndHorizonsOnDailyMetrics() {
		assertInvalid(request(List.of(ActorMetric.DAU, ActorMetric.RETENTION), null, null, window(1), List.of(7)));
		assertInvalid(request(List.of(ActorMetric.DAU), null, null, window(1), List.of(7)));
	}

	@Test
	void requiresHorizonsWithinRangeForCohorts() {
		assertInvalid(request(List.of(ActorMetric.RETENTION), null, null, window(1), List.of()));
		assertInvalid(request(List.of(ActorMetric.RETENTION), null, null, window(1), List.of(0)));
		assertInvalid(request(List.of(ActorMetric.RETENTION), null, null, window(1), List.of(366)));
	}

	@Test
	void capsTheCohortProbeBudgetAndTheDisplayWindow() {
		assertThat(plan(request(List.of(ActorMetric.RETENTION), null, null, window(90), range(30)), properties(1825))
			.horizonDays()).hasSize(30);
		assertInvalid(request(List.of(ActorMetric.RETENTION), null, null, window(91), range(30)));
		assertInvalid(request(List.of(ActorMetric.DAU), null, null, window(401), List.of()));
	}

	@Test
	void requiresAStreamOnlyWhenTheKindHasStreams() {
		assertThat(plan(request(List.of(ActorMetric.DAU), null, null, window(3), List.of()), properties(1825))
			.qualifyingNames()).containsExactly("visit.join");
		assertInvalid(request(List.of(ActorMetric.DAU), "missing", null, window(3), List.of()));
	}

	@Test
	void rejectsPartitionValuesForKindsWithoutAPartition() {
		assertInvalid(request(List.of(ActorMetric.DAU), null, "s1", window(3), List.of()));
	}

	@Test
	void readsNoHistoryWhileTheKindIsBackfilling() {
		ActorPlan plan = plan(request(List.of(ActorMetric.DAU), null, null, window(3), List.of()), properties(1825));
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan,
			new ActorCoverage(WATERMARK, FIRST.minusDays(10), false, LATENESS, 1L, 1L), properties(1825));

		assertThat(compiled.building()).isTrue();
		assertThat(compiled.statements()).isEmpty();
	}

	@Test
	void suppressesDaysAfterTheWatermarkDay() {
		ActorPlan plan = plan(request(List.of(ActorMetric.DAU), null, null, window(3), List.of()), properties(1825));
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan,
			new ActorCoverage(FIRST.minusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC), FIRST.minusDays(10),
				true, LATENESS, 1L, 1L), properties(1825));

		assertThat(compiled.statements()).isEmpty();
		assertThat(compiled.building()).isFalse();
	}

	@Test
	void rejectsALookbackPastTheRetainedScanBudget() {
		ActorPlan plan = plan(request(List.of(ActorMetric.NEW_ACTORS), null, null, window(3), List.of()),
			properties(30));

		assertThatThrownBy(() -> ActorQueryCompiler.compile(plan,
			new ActorCoverage(WATERMARK, FIRST.minusDays(60), true, LATENESS, 1L, 1L), properties(30)))
			.isInstanceOfSatisfying(ApiException.class,
				(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	@Test
	void settlesAnOutcomeOnlyAfterTheLatenessAllowance() {
		ActorCoverage coverage = new ActorCoverage(Instant.parse("2026-01-16T00:00:00Z"), FIRST, true, LATENESS, 1L, 1L);

		assertThat(coverage.settled(LocalDate.parse("2026-01-08"))).isTrue();
		assertThat(coverage.settled(LocalDate.parse("2026-01-09"))).isFalse();
		assertThat(coverage.provisionalFrom()).isEqualTo(LocalDate.parse("2026-01-09"));
	}

	@Test
	void scansFromTheDayAfterAnExpiredRetentionFloor() {
		ActorPlan plan = ActorQueryCompiler.plan(PROJECT, pack(), rules(),
			request(List.of(ActorMetric.DAU), null, null, window(3), List.of()), 30, properties(1825));
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan,
			new ActorCoverage(WATERMARK, FIRST.minusDays(60), true, LATENESS, 1L, 1L), properties(1825));

		assertThat(compiled.statements().getFirst().parameters()).containsEntry("scanFrom", "2026-01-03");
		assertThat(compiled.statements().getFirst().settings()).isNotNull();
	}

	private static void assertInvalid(ActorRequest request) {
		assertThatThrownBy(() -> plan(request, properties(1825)))
			.isInstanceOfSatisfying(ApiException.class,
				(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_query"));
	}

	private static ActorPlan plan(ActorRequest request, QueryProperties properties) {
		return ActorQueryCompiler.plan(PROJECT, pack(), rules(), request, RETENTION_DAYS, properties);
	}

	private static ActorRequest request(List<ActorMetric> metrics, String streamId, String partitionValue,
		ActorWindow window, List<Integer> horizons) {
		return new ActorRequest(metrics, streamId, partitionValue, window, horizons, null, null);
	}

	private static ActorWindow window(int days) {
		return new ActorWindow(FIRST, FIRST.plusDays(days - 1L));
	}

	private static List<Integer> range(int count) {
		return IntStream.rangeClosed(1, count).boxed().toList();
	}

	private static ActorRules rules() {
		return new ActorRules(1, KIND, "Visitor", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), null, ActorRules.Mode.NONE, List.of(),
			null, List.of("visit.join"), List.of());
	}

	private static ProjectPack pack() {
		return new ProjectPack("web", "Web", List.of(), List.of(), Map.of(), Map.of(), List.of(), List.of(),
			Map.of(), null, List.of());
	}

	private static QueryProperties properties(int maxRetainedLookbackDays) {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(maxRetainedLookbackDays), 2700, Duration.ofDays(1825));
	}
}
