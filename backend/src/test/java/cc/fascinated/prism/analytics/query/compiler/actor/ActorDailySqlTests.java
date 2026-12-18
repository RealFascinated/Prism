package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorVectors;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ActorDailySqlTests {

	private static final String KIND = "web";
	private static final String EVENT = "page_view";
	private static final int RETENTION_DAYS = 1825;
	private static final Duration LATENESS = Duration.ofDays(7);
	private static final Instant WATERMARK_FAR_AHEAD = Instant.parse("2027-01-01T00:00:00Z");
	private static final LocalDate HISTORY_FROM = LocalDate.parse("2025-12-01");
	private static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
		.withZone(ZoneOffset.UTC);

	private static ClickHouseTestDatabase database;

	private static Client client;
	private final UUID alpha = ActorVectors.project("alpha");
	private final UUID beta = ActorVectors.project("beta");

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@BeforeEach
	void migrateFreshSchema() {
		database.clear();
		publishActivity(alpha);
		publishActivity(beta);
	}

	@Test
	void rollingMembershipAndEntriesMatchVectorsThroughActorDay() {
		ActorVectors.insertEvents(client, ActorVectors.caseNamed("membership", "daily-and-rolling-distinct"),
			RETENTION_DAYS);
		Map<String, Map<String, GenericRecord>> rows = run(plan(alpha, null, List.of(ActorMetric.DAU, ActorMetric.WAU,
			ActorMetric.MAU, ActorMetric.NEW_ACTORS, ActorMetric.NEW_ENTRIES, ActorMetric.RETURNING_ENTRIES),
			window("2026-01-01", "2026-01-09")), WATERMARK_FAR_AHEAD);

		assertVectorMembership(rows, "2026-01-01", 2, 2, 2);
		assertVectorMembership(rows, "2026-01-02", 1, 2, 2);
		assertVectorMembership(rows, "2026-01-09", 1, 1, 2);
		assertThat(value(rows, "actor_days", "2026-01-01", "new_actors")).isEqualTo(2);
		assertThat(value(rows, "entry_first_days", "2026-01-01", "new_entries")).isEqualTo(2);
		assertThat(value(rows, "entries_total", "2026-01-01", "entries")).isEqualTo(3);
		assertThat(value(rows, "entries_total", "2026-01-02", "entries")).isEqualTo(1);
	}

	@Test
	void regressionSegmentRestrictsTheEntryCounts() {
		ActorVectors.insertEvents(client, ActorVectors.caseNamed("membership", "daily-and-rolling-distinct"),
			RETENTION_DAYS);
		ActorPlan segmented = ActorQueryCompiler.withSegment(plan(alpha, null,
			List.of(ActorMetric.NEW_ENTRIES, ActorMetric.RETURNING_ENTRIES), window("2026-01-01", "2026-01-09")),
			"actor_id = 'a2'");

		Map<String, Map<String, GenericRecord>> rows = run(segmented, WATERMARK_FAR_AHEAD);

		assertThat(value(rows, "entries_total", "2026-01-01", "entries")).isEqualTo(1);
		assertThat(value(rows, "entry_first_days", "2026-01-01", "new_entries")).isEqualTo(1);
	}

	@Test
	void rawEventsAtTheWatermarkDayGiveTheSameMembershipAsActorDay() {
		JsonNode caseNode = ActorVectors.caseNamed("membership", "daily-and-rolling-distinct");
		ActorVectors.insertEvents(client, caseNode, RETENTION_DAYS);
		long newestReceipt = 0;
		for (JsonNode event : caseNode.get("events")) {
			newestReceipt = Math.max(newestReceipt, event.get("received").asLong());
		}
		Map<String, Map<String, GenericRecord>> rows = run(plan(alpha, null, List.of(ActorMetric.DAU, ActorMetric.WAU,
			ActorMetric.MAU), window("2026-01-01", "2026-01-09")), Instant.ofEpochMilli(newestReceipt + 1));

		assertVectorMembership(rows, "2026-01-01", 2, 2, 2);
		assertVectorMembership(rows, "2026-01-02", 1, 2, 2);
		assertVectorMembership(rows, "2026-01-09", 1, 1, 2);
	}

	@Test
	void partitionSelectsOnlyItsOwnEventsAndProjectsStayIsolated() {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		insertPartitioned(alpha, "a1", "s1", today.minusDays(2));
		insertPartitioned(alpha, "a2", "s2", today.minusDays(2));
		insertPartitioned(beta, "a9", "s1", today.minusDays(2));
		insertPartitioned(alpha, "a3", "s1", today.minusDays(10));
		Instant watermark = Instant.now().plus(Duration.ofDays(1));

		ActorWindow window = new ActorWindow(today.minusDays(3), today);
		Map<String, Map<String, GenericRecord>> rows = run(plan(alpha, "s1", List.of(ActorMetric.DAU,
			ActorMetric.NEW_ACTORS), window), watermark);

		assertThat(value(rows, "actor_days", today.minusDays(2).toString(), "dau")).isEqualTo(1);
		assertThat(value(rows, "actor_days", today.minusDays(2).toString(), "new_actors")).isEqualTo(1);
	}

	@Test
	void serverScopeCountsProxiedEventsRoutedToItsBackendName() {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		insertPartitioned(alpha, "a1", "s1", today.minusDays(2));
		insertRouted(alpha, "a2", "proxy", "backend-s1", today.minusDays(2));
		insertRouted(alpha, "a3", "proxy", "backend-s2", today.minusDays(2));
		Instant watermark = Instant.now().plus(Duration.ofDays(1));

		ActorWindow window = new ActorWindow(today.minusDays(3), today);
		ActorPartition partition = new ActorPartition("s1", List.of("backend-s1"));
		Map<String, Map<String, GenericRecord>> rows = run(planPartition(alpha, partition, List.of(ActorMetric.DAU), window),
			watermark);

		assertThat(value(rows, "actor_days", today.minusDays(2).toString(), "dau")).isEqualTo(2);
	}

	@Test
	void returningActorsAndExtremaComeFromTheSameMembership() {
		ActorVectors.insertEvents(client, ActorVectors.caseNamed("membership", "daily-and-rolling-distinct"),
			RETENTION_DAYS);
		ActorWindow window = window("2026-01-01", "2026-01-09");
		Map<String, Map<String, GenericRecord>> rows = run(plan(alpha, null,
			List.of(ActorMetric.RETURNING_ACTORS), window), WATERMARK_FAR_AHEAD);

		assertThat(value(rows, "actor_days", "2026-01-01", "returning_actors")).isZero();
		assertThat(value(rows, "actor_days", "2026-01-02", "returning_actors")).isEqualTo(1);
		assertThat(value(rows, "actor_days", "2026-01-09", "returning_actors")).isEqualTo(1);

		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan(alpha, null,
			List.of(ActorMetric.FIRST_SEEN, ActorMetric.LAST_SEEN), window), coverage(WATERMARK_FAR_AHEAD),
			properties());
		ActorStatement extrema = compiled.statements().getFirst();
		Map<String, GenericRecord> byActor = new HashMap<>();
		for (GenericRecord record : client.queryAll(extrema.sql(), extrema.parameters())) {
			byActor.put(record.getString("actor_id"), record);
		}

		assertThat(byActor.keySet()).containsExactlyInAnyOrder("a1", "a2");
		assertThat(byActor.get("a1").getLong("first_seen_ms")).isEqualTo(1767261600000L);
		assertThat(byActor.get("a1").getLong("last_seen_ms")).isEqualTo(1767949200000L);
		assertThat(byActor.get("a2").getLong("first_seen_ms")).isEqualTo(1767254400000L);
		assertThat(byActor.get("a2").getLong("last_seen_ms")).isEqualTo(1767254400000L);
	}

	@Test
	void thirtyConsecutiveDatesForOneActorGiveAMonthOfOne() {
		for (int offset = 0; offset < 30; offset++) {
			insertView(alpha, "solo", LocalDate.parse("2026-01-01").plusDays(offset));
		}
		Map<String, Map<String, GenericRecord>> rows = run(plan(alpha, null,
			List.of(ActorMetric.DAU, ActorMetric.MAU), window("2026-01-30", "2026-01-30")), WATERMARK_FAR_AHEAD);

		assertThat(value(rows, "actor_days", "2026-01-30", "dau")).isEqualTo(1);
		assertThat(value(rows, "actor_days", "2026-01-30", "mau")).isEqualTo(1);
	}

	@Test
	void regressionCompleteDayMembershipHonorsThePinnedReceiptWatermark() {
		Instant watermark = Instant.parse("2026-01-03T12:00:00Z");
		Instant eventAt = Instant.parse("2026-01-02T12:00:00Z");
		publishActivity(alpha);
		ActorFixtures.insertEvent(client, alpha, KIND, EVENT, "visible", eventAt.toEpochMilli(),
			eventAt.plusSeconds(1).toEpochMilli(), "{}");
		ActorFixtures.insertEvent(client, alpha, KIND, EVENT, "late", eventAt.toEpochMilli(),
			watermark.plusSeconds(1).toEpochMilli(), "{}");

		ActorPlan plan = plan(alpha, null, List.of(ActorMetric.DAU), window("2026-01-02", "2026-01-02"));
		Map<String, Map<String, GenericRecord>> rows = run(plan, watermark);

		assertThat(value(rows, "actor_days", "2026-01-02", "dau")).isEqualTo(1);
	}

	private void assertVectorMembership(Map<String, Map<String, GenericRecord>> rows, String day, long dau,
		long wau, long mau) {
		assertThat(value(rows, "actor_days", day, "dau")).isEqualTo(dau);
		assertThat(value(rows, "actor_days", day, "wau")).isEqualTo(wau);
		assertThat(value(rows, "actor_days", day, "mau")).isEqualTo(mau);
	}

	private static ActorCoverage coverage(Instant watermark) {
		return new ActorCoverage(watermark, HISTORY_FROM, true, LATENESS, 1L, 1L);
	}

	/**
	 * @return the counts of one statement's column keyed by day, or {@code null} when the statement was not run
	 */
	private static Map<LocalDate, Long> column(Map<String, Map<String, GenericRecord>> rows, String statement,
		String column) {
		Map<String, GenericRecord> byDay = rows.get(statement);
		if (byDay == null) {
			return null;
		}
		Map<LocalDate, Long> counts = new HashMap<>();
		byDay.forEach((day, record) -> counts.put(LocalDate.parse(day), record.getLong(column)));
		return counts;
	}

	private Map<String, Map<String, GenericRecord>> run(ActorPlan plan, Instant watermark) {
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage(watermark), properties());
		assertThat(compiled.building()).isFalse();
		Map<String, Map<String, GenericRecord>> rows = new HashMap<>();
		for (ActorStatement statement : compiled.statements()) {
			Map<String, GenericRecord> byDay = new HashMap<>();
			for (GenericRecord record : client.queryAll(statement.sql(), statement.parameters())) {
				byDay.put(record.getString("day"), record);
			}
			rows.put(statement.name(), byDay);
		}
		return rows;
	}

	private static long value(Map<String, Map<String, GenericRecord>> rows, String statement, String day,
		String column) {
		GenericRecord record = rows.getOrDefault(statement, Map.of()).get(day);
		return record == null ? 0 : record.getLong(column);
	}

	private static ActorPlan plan(UUID projectId, String partitionValue, List<ActorMetric> metrics,
		ActorWindow window) {
		return planPartition(projectId, partitionValue == null ? null : new ActorPartition(partitionValue, List.of()),
			metrics, window);
	}

	private static ActorPlan planPartition(UUID projectId, ActorPartition partition, List<ActorMetric> metrics,
		ActorWindow window) {
		ActorRules rules = rules();
		ActorRequest request = new ActorRequest(metrics, null, partition, window, List.of(), null, null);
		return ActorQueryCompiler.plan(projectId, pack(), rules, request, RETENTION_DAYS, properties());
	}

	private static ActorWindow window(String first, String last) {
		return new ActorWindow(LocalDate.parse(first), LocalDate.parse(last));
	}

	/**
	 * Writes one page view received the same second, so the watermark sees it and the partition is empty.
	 */
	private void insertView(UUID projectId, String actorId, LocalDate day) {
		String timestamp = TIMESTAMP_FORMAT.format(day.atTime(12, 0).atZone(ZoneOffset.UTC).toInstant());
		String received = TIMESTAMP_FORMAT.format(day.atTime(12, 0, 1).atZone(ZoneOffset.UTC).toInstant());
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days, properties) VALUES ('" + projectId + "', '" + KIND + "', '" + EVENT + "', '" + actorId
			+ "', '" + timestamp + "', '" + received + "', " + RETENTION_DAYS + ", '{}')").join();
	}

	private static ActorRules rules() {
		return new ActorRules(1, KIND, "Visitor", Set.of(ApiKeyKind.PUBLIC),
			new ActorRules.Identity("actor_id", ValueFormat.TEXT), Map.of(), "server", ActorRules.Mode.NONE, List.of(),
			null, List.of(EVENT), List.of(), null);
	}

	private static ProjectPack pack() {
		ProjectPack.EventDescriptor pageView = new ProjectPack.EventDescriptor(EVENT, "Page view", List.of("web"), true,
			List.of(), List.of(), List.of(), null);
		return new ProjectPack("web", "Web", List.of(), List.of(), Map.of(), Map.of(), List.of(pageView), List.of(),
			Map.of(), null, List.of(), List.of());
	}

	private static QueryProperties properties() {
		return new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100, 1_000_000L,
			Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700, Duration.ofDays(1825), 250000L, 90);
	}

	private void publishActivity(UUID projectId) {
		new ActorActivityNames(client).publish(projectId, KIND, 1, rules());
	}

	/**
	 * Writes one proxy event that names the server that reported it and the backend the player was routed to.
	 */
	private void insertRouted(UUID projectId, String actorId, String server, String toServer, LocalDate day) {
		String timestamp = TIMESTAMP_FORMAT.format(day.atTime(12, 0).atZone(ZoneOffset.UTC).toInstant());
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, retention_days, "
			+ "properties) VALUES ('" + projectId + "', '" + KIND + "', '" + EVENT + "', '" + actorId + "', '"
			+ timestamp + "', " + RETENTION_DAYS + ", '{\"server\":\"" + server + "\",\"to_server\":\"" + toServer
			+ "\"}')").join();
	}

	/**
	 * Writes one page view that carries a {@code server} property, received now, so the partition filter sees it.
	 */
	private void insertPartitioned(UUID projectId, String actorId, String server, LocalDate day) {
		String timestamp = TIMESTAMP_FORMAT.format(day.atTime(12, 0).atZone(ZoneOffset.UTC).toInstant());
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, retention_days, "
			+ "properties) VALUES ('" + projectId + "', '" + KIND + "', '" + EVENT + "', '" + actorId + "', '"
			+ timestamp + "', " + RETENTION_DAYS + ", '{\"server\":\"" + server + "\"}')").join();
	}
}
