package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.ActorFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests that only read share one seeded project. A test that writes seeds its own, so its rows cannot change the
 * answer another test reads.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ActorPresenceTests extends ActorAnswerTestBase {

	private static final int RETENTION_DAYS = 30;
	private static final int LONG_RETENTION_DAYS = 800;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant ACTIVITY = Instant.parse("2026-12-05T12:00:00Z");
	private static final String DAY_START = "2026-12-05T00:00:00Z";
	private static final String DAY_END = "2026-12-06T00:00:00Z";
	private static final String SERVER = "0190d7c2-6b1e-7a3f-8c00-000000000001";
	private static final String OTHER_SERVER = "0190d7c2-6b1e-7a3f-8c00-000000000002";
	private static final Instant BUSY_FROM = ACTIVITY.plusMillis(433_500L);
	private static final Instant BUSY_TO = ACTIVITY.plusMillis(9_667_001L);
	private static final int BUSY_VISITS = 60;
	private static final String NEXT_DAY_END = "2026-12-07T00:00:00Z";

	@Autowired
	private QueryWindows queryWindows;

	private final List<Visit> visits = new ArrayList<>();
	private ActorPresenceService presence;
	private UUID readOnlyProjectId;
	private UUID busyProjectId;

	/**
	 * Builds the presence service at the watermark's clock and seeds the project the read-only tests share.
	 */
	@BeforeAll
	void seedSharedProject() {
		presence = new ActorPresenceService(actorKinds, snapshots, runner, presenceReader, countReader,
			queryProperties, ingestProperties, watermarkClock(), queryWindows, (resolvedProject, resolvedServer) -> Optional.empty());
		readOnlyProjectId = seedProject();
		publish(readOnlyProjectId);
		busyProjectId = seedProject();
		Random random = new Random(7);
		for (int visit = 0; visit < BUSY_VISITS; visit++) {
			long start = ACTIVITY.toEpochMilli() + random.nextLong(3 * 3_600_000L);
			long length = 1_000L + random.nextLong(visit % 3 == 0 ? 3_600_000L : 90_000L);
			visits.add(new Visit(start, start + length));
			ActorFixtures.insertVisit(client, busyProjectId, KIND, "visitor-" + visit, start, length);
		}
		publish(busyProjectId);
	}

	private UUID seedProject() {
		return seedKind(RETENTION_DAYS, HISTORY);
	}

	@Test
	void retainedReachCountsDistinctActorsActiveInTheRange() {
		UUID projectId = seedProject();
		insertActivity(projectId, "actor-one", "player.join", "{}");
		insertActivity(projectId, "actor-two", "player.join", "{}");
		publish(projectId);

		PresenceResult result = presence(projectId, "retained_reach", DAY_START, DAY_END, "", "");

		assertThat(result.status()).isEqualTo("ok");
		assertThat(result.retainedReach()).isEqualTo(2L);
		assertThat(result.firstObservedCount()).isNull();
	}

	@Test
	void firstObservedCountOnlyCountsActorsFirstSeenInTheRange() {
		UUID projectId = seedProject();
		insertActivity(projectId, "actor-one", "player.join", "{}");
		insertActivity(projectId, "actor-two", "player.join", "{}");
		publish(projectId);

		PresenceResult inRange = presence(projectId, "first_observed_count", DAY_START, DAY_END, "", "");
		PresenceResult afterRange = presence(projectId, "first_observed_count", DAY_END, NEXT_DAY_END, "", "");

		assertThat(inRange.firstObservedCount()).isEqualTo(2L);
		assertThat(afterRange.firstObservedCount()).isZero();
	}

	@Test
	void regressionRetainedReadsSpanHistoryOlderThanTheTimeRangeCap() {
		Instant olderHistory = Instant.parse("2025-09-01T00:00:00Z");
		Instant oldActivity = Instant.parse("2025-10-01T12:00:00Z");
		UUID projectId = seedKind(LONG_RETENTION_DAYS, olderHistory);
		insertActivityAt(projectId, oldActivity, "old-actor", "player.join", "{}");
		insertActivityAt(projectId, oldActivity, "old-actor", "network.join",
			mapper.writeValueAsString(Map.of("join_host", "old.example")));
		publish(projectId);
		String oldDay = "2025-10-01T00:00:00Z";
		String oldNextDay = "2025-10-02T00:00:00Z";

		PresenceResult reach = presence(projectId, "retained_reach", oldDay, oldNextDay, "", "");
		PresenceResult.Acquisition acquisition = presence(projectId, "acquisition_breakdown", oldDay, oldNextDay,
			"\"acquisition_dimension\":\"join_host\",", "").acquisition();
		assertThat(reach.retainedReach()).isEqualTo(1L);
		assertThat(acquisition.total()).isEqualTo(1L);

		assertThatThrownBy(() -> presence(projectId, "presence_series", "2025-09-01T00:00:00Z",
			WATERMARK.toString(), "\"interval\":\"1d\",", ""))
			.isInstanceOf(ApiException.class)
			.hasMessageContaining("The time range can be at most 400 days");
	}

	@Test
	void presenceSeriesIsZeroForCoveredBucketsWithoutSessionsAndNullOutsideHistory() {
		PresenceResult result = presence(readOnlyProjectId, "presence_series", "2026-12-01T22:00:00Z", DAY_END,
			"\"interval\":\"1h\",", "");

		assertThat(result.timestamps()).hasSize(98);
		assertThat(result.series()).hasSize(1);
		PresenceResult.Series network = result.series().getFirst();
		assertThat(network.group()).isNull();
		assertThat(network.peak()).isZero();
		assertThat(network.peakTime()).isNull();
		assertThat(network.pcu().subList(0, 2)).containsExactly(null, null);
		assertThat(network.pcu().subList(2, 98)).allMatch((value) -> value == 0L);
		assertThat(network.peakAt().get(5)).isNull();
		assertThat(result.quality()).isEqualTo("partial");
	}

	@ParameterizedTest
	@ValueSource(strings = {"10s", "1m", "2m", "5m", "10m", "15m", "30m", "1h"})
	void everyBucketWidthTellsTheSameOfTheVisits(String interval) {
		PresenceResult result = presence(busyProjectId, "presence_series", BUSY_FROM.toString(), BUSY_TO.toString(),
			"\"interval\":\"" + interval + "\",", "");

		PresenceResult.Series series = result.series().getFirst();
		long width = Duration.parse("PT" + interval.toUpperCase(Locale.ROOT)).toMillis();
		for (int bucket = 0; bucket < result.timestamps().size(); bucket++) {
			long from = result.timestamps().get(bucket);
			Highest expected = highest(from, from + width);
			assertThat(series.ccu().get(bucket)).as("level at " + from).isEqualTo(level(from));
			assertThat(series.pcu().get(bucket)).as("peak from " + from).isEqualTo(expected.level());
			assertThat(series.peakAt().get(bucket)).as("peak time from " + from).isEqualTo(expected.at());
		}
		Highest ofRange = highest(BUSY_FROM.toEpochMilli(), BUSY_TO.toEpochMilli());
		assertThat(series.peak()).isEqualTo(ofRange.level());
		assertThat(series.peakTime()).isEqualTo(ofRange.at());
	}

	private record Visit(long start, long end) {
	}

	private record Highest(long level, Long at) {
	}

	private long level(long at) {
		return visits.stream().filter((visit) -> visit.start() <= at && at < visit.end()).count();
	}

	private Highest highest(long from, long to) {
		return LongStream.concat(LongStream.of(from), visits.stream().mapToLong(Visit::start))
			.filter((at) -> at >= from && at < to).sorted().mapToObj((at) -> new Highest(level(at), at))
			.filter((highest) -> highest.level() > 0).reduce((first, next) -> next.level() > first.level() ? next : first)
			.orElse(new Highest(0, null));
	}

	@Test
	void networkPresenceCombinesTouchingVisitsAtTheSameInstant() {
		UUID projectId = seedProject();
		long start = ACTIVITY.toEpochMilli();
		ActorFixtures.insertVisit(client, projectId, KIND, "actor-one", start, 1_000L);
		insertServerVisit(projectId, "actor-one", start + 1_000L, start + 2_000L);
		publish(projectId);

		PresenceResult result = presence(projectId, "presence_series", DAY_START, DAY_END, "\"interval\":\"1h\",", "");

		assertThat(result.series().getFirst().peak()).isEqualTo(1L);
		assertThat(result.series().getFirst().peakTime()).isEqualTo(start);
	}

	@Test
	void aServerThatOnlyJustBecameTheBusiestKeepsItsHistory() {
		UUID projectId = seedProject();
		long start = ACTIVITY.toEpochMilli();
		insertServerVisit(projectId, "actor-one", start, start + 600_000L);
		long now = WATERMARK.toEpochMilli() - 60_000L;
		for (String busy : List.of("actor-two", "actor-three")) {
			insertActivityAt(projectId, ACTIVITY, busy, "player.join", "{\"server\":\"" + OTHER_SERVER + "\"}");
			insertActivityAt(projectId, ACTIVITY.plusSeconds(60), busy, "player.quit", "{\"server\":\"" + OTHER_SERVER + "\"}");
		}
		for (String arrival : List.of("actor-four", "actor-five", "actor-six")) {
			ActorFixtures.insertEvent(client, projectId, KIND, "player.join", arrival, now, now,
				"{\"server\":\"" + SERVER + "\"}");
		}
		publish(projectId);
		ActorPins pins = snapshots.snapshot(projectId, KIND).pins();
		LocalDate today = LocalDate.ofInstant(WATERMARK, ZoneOffset.UTC);
		ActorScan scan = new ActorScan(pins.floor(), today.plusDays(1), pins.floor(), today, WATERMARK, pins);
		PresenceWindow window = new PresenceWindow(start, WATERMARK.toEpochMilli(), WATERMARK.toEpochMilli(), start, 3_600_000L, 1);

		PresenceReader.Ranked ranked = presenceReader.ranked(scan, window, 1);

		assertThat(ranked.total()).isEqualTo(2);
		assertThat(ranked.timelines()).containsOnlyKeys(SERVER);
		assertThat(ranked.timelines().get(SERVER).summary().peak()).isEqualTo(3);
		assertThat(ranked.timelines().get(SERVER).buckets().peaks()).containsExactly(1);
	}

	@Test
	void regressionServerFilteredSeriesReportsThatServersPeak() {
		UUID projectId = seedProject();
		long start = ACTIVITY.toEpochMilli();
		insertServerVisit(projectId, "actor-one", start, start + 3_600_000L);
		insertServerVisit(projectId, "actor-two", start + 3_600_000L, start + 3_601_000L);
		publish(projectId);

		PresenceResult result = presence(projectId, "presence_series", DAY_START, DAY_END, "\"interval\":\"1h\","
			+ "\"filters\":[{\"property\":\"server\",\"op\":\"eq\",\"value\":\"" + SERVER + "\"}],", "");

		assertThat(result.series()).hasSize(1);
		assertThat(result.series().getFirst().peak()).isEqualTo(1L);
	}

	@Test
	void acquisitionBreakdownGroupsActorsByTheirFirstTouchValue() {
		UUID projectId = seedProject();
		insertEntrant(projectId, "actor-one", "first.example");
		insertEntrant(projectId, "actor-two", "second.example");
		publish(projectId);

		PresenceResult result = presence(projectId, "acquisition_breakdown", DAY_START, DAY_END,
			"\"acquisition_dimension\":\"join_host\",", ",\"membership\":\"window\"");

		PresenceResult.Acquisition acquisition = result.acquisition();
		assertThat(acquisition.total()).isEqualTo(2L);
		assertThat(acquisition.incomplete()).isZero();
		assertThat(acquisition.groups()).extracting(PresenceResult.Group::value)
			.containsExactlyInAnyOrder("first.example", "second.example");
		assertThat(acquisition.remainder()).isZero();
	}

	@Test
	void regressionAbsentFirstTouchValueIsNotMergedWithALiteralUnknownValue() {
		UUID projectId = seedProject();
		insertEntrant(projectId, "literal-unknown", "Unknown");
		insertActivity(projectId, "no-host", "network.join", "{}");
		insertActivity(projectId, "no-host", "player.join", "{}");
		publish(projectId);

		PresenceResult.Acquisition acquisition = presence(projectId, "acquisition_breakdown", DAY_START, DAY_END,
			"\"acquisition_dimension\":\"join_host\",", ",\"membership\":\"window\"").acquisition();

		assertThat(acquisition.groups()).extracting(PresenceResult.Group::value).containsExactlyInAnyOrder("Unknown", null);
		assertThat(acquisition.groups()).extracting(PresenceResult.Group::count).containsExactly(1L, 1L);
	}

	@ParameterizedTest
	@MethodSource("rejectedPresenceRequests")
	void rejectsBadPresenceRequests(String presenceFields, String expectedMessage) {
		assertThatThrownBy(() -> presence(readOnlyProjectId, "retained_reach", DAY_START, DAY_END, "", presenceFields))
			.isInstanceOf(ApiException.class)
			.hasMessageContaining(expectedMessage);
	}

	static List<Arguments> rejectedPresenceRequests() {
		return List.of(
			Arguments.of(",\"group_by\":\"server\"", "group_by applies to presence_series only"),
			Arguments.of(",\"as_of\":\"2026-11-01T00:00:00Z\"", "as_of"));
	}

	@Test
	void changedSnapshotRevisionIsConflict() {
		assertThatThrownBy(() -> presence(readOnlyProjectId, "retained_reach", DAY_START, DAY_END, "",
			",\"snapshot_revision\":99"))
			.isInstanceOf(ApiException.class)
			.satisfies((exception) -> assertThat(((ApiException) exception).getCode())
				.isEqualTo("presence_snapshot_moved"));
	}

	@Test
	void answerExactlyAtTheStaleThresholdIsFresh() {
		PresenceResult atThreshold = presence(readOnlyProjectId, "retained_reach", DAY_START, DAY_END, "",
			",\"as_of\":\"" + WATERMARK.minusSeconds(150) + "\"");
		PresenceResult pastThreshold = presence(readOnlyProjectId, "retained_reach", DAY_START, DAY_END, "",
			",\"as_of\":\"" + WATERMARK.minusSeconds(151) + "\"");

		assertThat(atThreshold.stale()).isFalse();
		assertThat(atThreshold.quality()).isEqualTo("fresh");
		assertThat(pastThreshold.stale()).isTrue();
		assertThat(pastThreshold.quality()).isEqualTo("stale");
	}

	/**
	 * Runs a presence query against a project and returns its presence answer.
	 *
	 * @param projectId the project the query reads
	 * @param topLevelFields request fields outside the presence block, each followed by a comma, or empty
	 * @param presenceFields extra presence fields, each preceded by a comma, or empty
	 */
	private PresenceResult presence(UUID projectId, String measure, String from, String to, String topLevelFields,
		String presenceFields) {
		String json = "{" + topLevelFields + "\"source\":\"actors\",\"actor_kind\":\"" + KIND + "\",\"from\":\""
			+ from + "\",\"to\":\"" + to + "\",\"presence\":{\"measure\":\"" + measure + "\"" + presenceFields + "}}";
		ObjectNode body = (ObjectNode) mapper.readTree(json);
		QueryRequest request = mapper.treeToValue(body, QueryRequest.class);
		return presence.query(projectId, projects.findById(projectId).orElseThrow(), request).presence();
	}

	private void insertServerVisit(UUID projectId, String actorId, long startMillis, long endMillis) {
		ActorFixtures.insertEvent(client, projectId, KIND, "player.join", actorId, startMillis, startMillis,
			"{\"server\":\"" + SERVER + "\"}");
		ActorFixtures.insertEvent(client, projectId, KIND, "player.quit", actorId, endMillis, endMillis,
			"{\"server\":\"" + SERVER + "\"}");
	}

	private void insertEntrant(UUID projectId, String actorId, String host) {
		insertActivity(projectId, actorId, "network.join", mapper.writeValueAsString(Map.of("join_host", host)));
		insertActivity(projectId, actorId, "player.join", "{}");
	}

	private void insertActivity(UUID projectId, String actorId, String event, String properties) {
		insertActivityAt(projectId, ACTIVITY, actorId, event, properties);
	}

	private void insertActivityAt(UUID projectId, Instant when, String actorId, String event, String properties) {
		long at = when.toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, KIND, event, actorId, at, at + 1_000, properties);
	}
}
