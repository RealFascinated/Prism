package cc.fascinated.prism.analytics.query.compiler.actor.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent;
import cc.fascinated.prism.analytics.actor.service.session.SessionDiff;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.SessionFixtures;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

class ActorSessionSqlTests {

	private static final String KIND = "player";
	/** Long enough that no TTL expires a test row; the fixed dates below sit well inside it. */
	private static final int RETENTION_DAYS = 1825;
	private static final Duration LATENESS = Duration.ofDays(7);
	private static final LocalDate HISTORY_FROM = LocalDate.parse("2026-05-01");
	private static final LocalDate DAY_ONE = LocalDate.parse("2026-06-01");
	/** Midnight of {@link #DAY_ONE} in epoch milliseconds. */
	private static final long DAY = 1_780_272_000_000L;
	private static final long HOUR = 3_600_000L;
	private static final long MINUTE = 60_000L;
	private static final Instant WATERMARK = Instant.parse("2026-06-10T00:00:00Z");

	private static ClickHouseTestDatabase database;

	private static Client client;
	private final UUID alpha = ActorVectors.project("alpha");

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@BeforeEach
	void migrateFreshSchema() {
		database.clear();
	}

	@Test
	void pendingLengthsAndCensoredStartsAreExcluded() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + HOUR + 4, CloseReason.QUIT, false, List.of()),
			session("b", "backend", Scope.ACTOR, "", 1, DAY + 3 * HOUR, DAY + 3 * HOUR + 100, CloseReason.PENDING,
				false, List.of()),
			session("c", "backend", Scope.ACTOR, "", 1, DAY + 4 * HOUR, DAY + 4 * HOUR + 50, CloseReason.QUIT, true,
				List.of()),
			session("d", "backend", Scope.ACTOR, "", 1, DAY + 5 * HOUR, DAY + 5 * HOUR + 2, CloseReason.QUIT, false,
				List.of())));

		GenericRecord totals = runTotals(1, null);

		assertThat(totals.getLong("sessions")).as("the censored start is not counted").isEqualTo(3);
		assertThat(totals.getLong("closed_sessions")).as("the pending session has no closed length").isEqualTo(2);
		assertThat(totals.getDouble("median_session_ms")).as("the median of the two closed lengths, 2 and 4").isEqualTo(3.0);
		assertThat(totals.getLong("incomplete_sessions")).isEqualTo(1);
		assertThat(totals.getLong("censored_sessions")).as("the censored start is reported apart").isEqualTo(1);
	}

	@Test
	void backendOnlyHopCountsTwoSessionsAndOnePlayer() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("p", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + HOUR + 5 * MINUTE, CloseReason.QUIT, false,
				List.of()),
			session("p", "backend", Scope.ACTOR, "", 1, DAY + HOUR + 5 * MINUTE, DAY + HOUR + 7 * MINUTE,
				CloseReason.QUIT, false, List.of())));

		GenericRecord totals = runTotals(1, null);

		assertThat(totals.getLong("sessions")).isEqualTo(2);
		assertThat(totals.getLong("starters")).isEqualTo(1);
	}

	@Test
	void partitionFilterCountsOnlyThatPartitionsVisits() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("p", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + HOUR + 20 * MINUTE, CloseReason.QUIT, false,
				List.of()),
			session("p", "backend", Scope.PARTITION, "lobby", 1, DAY + HOUR, DAY + HOUR + 10 * MINUTE,
				CloseReason.QUIT, false, List.of()),
			session("p", "backend", Scope.PARTITION, "survival", 1, DAY + HOUR + 10 * MINUTE,
				DAY + HOUR + 20 * MINUTE, CloseReason.QUIT, false, List.of())));

		GenericRecord lobby = runTotals(1, "lobby");

		assertThat(lobby.getLong("sessions")).isEqualTo(1);
		assertThat(lobby.getDouble("median_session_ms")).isEqualTo(10.0 * MINUTE);
	}

	@ParameterizedTest
	@CsvSource({"120, 1", "90, 2"})
	void peakConcurrencyCountsOverlappingVisitsOnceAndEachConnectedTimeOnce(long secondStartMinutes, long expectedPeak) {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + 2 * HOUR, CloseReason.QUIT, false, List.of()),
			session("b", "backend", Scope.ACTOR, "", 1, DAY + secondStartMinutes * MINUTE,
				DAY + secondStartMinutes * MINUTE + HOUR, CloseReason.QUIT, false, List.of())));

		GenericRecord day = runLifecycle(1, 1).getFirst();

		assertThat(day.getLong("pcu")).isEqualTo(expectedPeak);
		assertThat(day.getLong("connected_ms")).as("both visits, each connected time once").isEqualTo(2 * HOUR);
	}

	@Test
	void connectedTimeSplitsAcrossMidnight() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "backend", Scope.ACTOR, "", 1, DAY + 23 * HOUR, DAY + 25 * HOUR, CloseReason.QUIT, false,
				List.of())));

		List<GenericRecord> days = runLifecycle(1, 2);

		assertThat(days).as("one row per day of the window").hasSize(2);
		assertThat(days.get(0).getLong("connected_ms")).isEqualTo(HOUR);
		assertThat(days.get(1).getLong("connected_ms")).isEqualTo(HOUR);
		assertThat(days.get(1).getLong("ccu")).as("the session is still online at the next midnight").isEqualTo(1);
	}

	@Test
	void sessionsEndingAtDayStartNoLongerCountAtThatDayStart() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "backend", Scope.ACTOR, "", 1, DAY + 23 * HOUR, DAY + 24 * HOUR, CloseReason.QUIT, false,
				List.of()),
			session("b", "backend", Scope.ACTOR, "", 1, DAY + 23 * HOUR, DAY + 24 * HOUR, CloseReason.QUIT, false,
				List.of()),
			session("c", "backend", Scope.ACTOR, "", 1, DAY + 24 * HOUR, DAY + 25 * HOUR, CloseReason.QUIT, false,
				List.of())));

		List<GenericRecord> days = runLifecycle(1, 2);

		assertSoftly((assertions) -> {
			assertions.assertThat(days.get(0).getLong("pcu")).as("both sessions of the first day").isEqualTo(2);
			assertions.assertThat(days.get(1).getLong("ccu")).as("only the session that begins at midnight").isEqualTo(1);
			assertions.assertThat(days.get(1).getLong("pcu")).as("the ended sessions do not raise the peak").isEqualTo(1);
		});
	}

	@Test
	void activeTimeIsUnavailableForDaysWithoutBackendActivity() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "proxy", Scope.ACTOR, "", 1, DAY + HOUR, DAY + 2 * HOUR, CloseReason.QUIT, false, List.of()),
			session("b", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + 2 * HOUR, CloseReason.QUIT, false,
				List.of(new Range(DAY + HOUR, DAY + HOUR + 10 * MINUTE))),
			session("c", "proxy", Scope.ACTOR, "", 1, DAY + 25 * HOUR, DAY + 26 * HOUR, CloseReason.QUIT, false,
				List.of())));

		List<GenericRecord> days = runLifecycle(1, 2);

		assertThat(days.get(0).getLong("active_ms")).isEqualTo(10 * MINUTE);
		assertThat(days.get(1).getObject("active_ms")).as("a day with only proxy sessions has no active time").isNull();
	}

	@Test
	void regressionActiveTimeFromAStreamOutsideTheActivityStreamsIsNotHidden() {
		SessionFixtures.insertStoredSessions(client, List.of(
			session("a", "proxy", Scope.ACTOR, "", 1, DAY + HOUR, DAY + 2 * HOUR, CloseReason.QUIT, false,
				List.of(new Range(DAY + HOUR, DAY + HOUR + 10 * MINUTE)))));

		List<GenericRecord> days = runLifecycle(1, 1);

		assertThat(days.get(0).getLong("active_ms")).isEqualTo(10 * MINUTE);
	}

	@Test
	void supersededAndNewerVersionsFollowThePinnedRevision() {
		SessionRow first = session("a", "backend", Scope.ACTOR, "", 2, DAY + HOUR, DAY + 2 * HOUR, CloseReason.QUIT,
			false, List.of());
		SessionRow longer = session("a", "backend", Scope.ACTOR, "", 5, DAY + HOUR, DAY + 3 * HOUR, CloseReason.QUIT,
			false, List.of());
		SessionFixtures.insertStoredSessions(client, List.of(first, first.tombstone(3, DAY + 3 * HOUR), longer));

		GenericRecord beforeRepublish = runTotals(4, null);
		GenericRecord afterRepublish = runTotals(5, null);

		assertThat(beforeRepublish.getLong("sessions")).as("the tombstone hides the session at revision 4").isZero();
		assertThat(beforeRepublish.getObject("median_session_ms")).isNull();
		assertThat(afterRepublish.getDouble("median_session_ms")).isEqualTo(2.0 * HOUR);
	}

	@Test
	void regressionStreamFilterUsesTheNewestVisibleVersion() {
		SessionRow backend = session("a", "backend", Scope.ACTOR, "", 1, DAY + HOUR, DAY + 2 * HOUR,
			CloseReason.QUIT, false, List.of());
		SessionRow proxy = session("a", "proxy", Scope.ACTOR, "", 2, DAY + HOUR, DAY + 2 * HOUR,
			CloseReason.QUIT, false, List.of());
		SessionFixtures.insertStoredSessions(client, List.of(backend, proxy));

		assertThat(runTotals(1, null, "backend").getLong("sessions")).isEqualTo(1);
		assertThat(runTotals(2, null, "proxy").getLong("sessions")).isEqualTo(1);
		ActorRequest lifecycle = new ActorRequest(List.of(ActorMetric.CONNECTED_MS), "backend", null,
			new ActorWindow(DAY_ONE, DAY_ONE), List.of(), null, null);
		GenericRecord lifecycleRow = run(compile(lifecycle, 2).getFirst()).getFirst();

		assertSoftly((assertions) -> {
			assertions.assertThat(runTotals(2, null, "backend").getLong("sessions"))
				.as("starts for the replaced stream").isZero();
			assertions.assertThat(lifecycleRow.getLong("connected_ms"))
				.as("connected time for the replaced stream").isZero();
		});
	}

	@Test
	void regressionClosedWebVisitDurationSpansItsEvidence() {
		ObjectMapper mapper = new ObjectMapper();
		ProjectPack genericPack = new PackRegistry(mapper, List.of("generic"), Set.of("default"), Set.of()).require("generic");
		ActorRules visitor = genericPack.presets().get("web");
		long firstAt = DAY + HOUR;
		long lastAt = firstAt + 5 * MINUTE;
		SessionReplay replay = new SessionReplay(visitor, null);
		replay.feed(List.of(
			new ReplayEvent(firstAt, firstAt, ReplayEvent.Role.HEARTBEAT, "", Map.of()),
			new ReplayEvent(lastAt, lastAt, ReplayEvent.Role.HEARTBEAT, "", Map.of())));
		SessionDiff.Target target = new SessionDiff.Target(alpha, visitor.kind(), "visitor", 1, RETENTION_DAYS, lastAt);
		SessionFixtures.insertStoredSessions(client,
			SessionDiff.diff(target, replay.finish(WATERMARK.toEpochMilli()).sessions(), List.of()));

		ActorRequest request = new ActorRequest(List.of(ActorMetric.AVG_SESSION_MS, ActorMetric.MEDIAN_SESSION_MS),
			null, null, new ActorWindow(DAY_ONE, DAY_ONE), List.of(), null, null);
		ActorPlan plan = ActorQueryCompiler.plan(alpha, genericPack, visitor, request, RETENTION_DAYS, TestProperties.query());
		ActorCoverage coverage = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, 1, 1);
		GenericRecord totals = run(ActorQueryCompiler.compile(plan, coverage, TestProperties.query()).statements().getFirst())
			.getFirst();

		assertThat(totals.getLong("sessions")).isEqualTo(1);
		assertSoftly((assertions) -> {
			assertions.assertThat(totals.getDouble("avg_session_ms")).isEqualTo(5.0 * MINUTE);
			assertions.assertThat(totals.getDouble("median_session_ms")).isEqualTo(5.0 * MINUTE);
		});
	}

	private SessionRow session(String actorId, String streamId, Scope scope, String partitionKey, long revision,
		long startAt, long endAt, CloseReason reason, boolean leftCensored, List<Range> active) {
		boolean estimated = reason == CloseReason.NEXT_JOIN || reason == CloseReason.IDLE
			|| reason == CloseReason.GAP || reason == CloseReason.OPEN;
		boolean incomplete = reason == CloseReason.OPEN || reason == CloseReason.PENDING;
		long activeMs = active.stream().mapToLong((range) -> range.end() - range.start()).sum();
		return new SessionRow(alpha, KIND, actorId, streamId, scope, partitionKey, revision, false, startAt, endAt,
			startAt, List.of(new Range(startAt, endAt)), active, activeMs, reason, leftCensored, estimated, incomplete,
			Map.of(), RETENTION_DAYS);
	}

	private GenericRecord runTotals(long revision, String partitionValue) {
		return runTotals(revision, partitionValue, null);
	}

	private GenericRecord runTotals(long revision, String partitionValue, String streamId) {
		ActorPartition partition = partitionValue == null ? null : new ActorPartition(partitionValue, List.of());
		ActorRequest request = new ActorRequest(List.of(ActorMetric.SESSIONS, ActorMetric.SESSION_STARTERS,
			ActorMetric.MEDIAN_SESSION_MS, ActorMetric.AVG_SESSION_MS), streamId, partition,
			new ActorWindow(DAY_ONE, DAY_ONE), List.of(), null, null);
		return run(compile(request, revision).getFirst()).getFirst();
	}

	private List<GenericRecord> runLifecycle(long revision, long dayCount) {
		ActorRequest request = new ActorRequest(List.of(ActorMetric.CONNECTED_MS, ActorMetric.ACTIVE_MS,
			ActorMetric.CCU, ActorMetric.PCU), null, null,
			new ActorWindow(DAY_ONE, DAY_ONE.plusDays(dayCount - 1)), List.of(), null, null);
		return run(compile(request, revision).getFirst());
	}

	private List<ActorStatement> compile(ActorRequest request, long revision) {
		ActorPlan plan = ActorQueryCompiler.plan(alpha, pack(), rules(), request, RETENTION_DAYS, TestProperties.query());
		ActorCoverage coverage = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, revision, revision);
		return ActorQueryCompiler.compile(plan, coverage, TestProperties.query()).statements();
	}

	private static List<GenericRecord> run(ActorStatement statement) {
		return client.queryAll(statement.sql(), statement.parameters());
	}

	private static ActorRules rules() {
		ActorRules.StreamKeys backendKeys = new ActorRules.StreamKeys("server", null, 64, null, 0L,
			new ActorRules.ActivityWindow("active_ms", "window_ms", 3_600_000L));
		ActorRules.Stream proxy = new ActorRules.Stream("proxy", false, List.of("direct"), "network.join",
			"network.heartbeat", "network.quit", null, 60, null);
		ActorRules.Stream backend = new ActorRules.Stream("backend", false, List.of("paper"), "player.join",
			"player.heartbeat", "player.quit", null, 60, backendKeys);
		return new ActorRules(1, KIND, "Player", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), "server", ActorRules.Mode.LIFECYCLE,
			List.of(proxy, backend), null, List.of(), List.of(), null);
	}

	private static ProjectPack pack() {
		return new ProjectPack("test", "Test", List.of(), List.of(), Map.of(), Map.of(), List.of(), List.of(),
			Map.of(), null, List.of(), List.of());
	}

}
