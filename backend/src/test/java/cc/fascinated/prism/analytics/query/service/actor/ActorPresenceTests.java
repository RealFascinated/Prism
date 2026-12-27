package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.actor.service.maintenance.FirstTouchMaintenance;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.node.ObjectNode;

/**
 * Tests that only read share one seeded project. A test that writes seeds its own, so its rows cannot change the
 * answer another test reads.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ActorPresenceTests extends ActorAnswerTestBase {

	private static final String KIND = "player";
	private static final int RETENTION_DAYS = 30;
	private static final int LONG_RETENTION_DAYS = 800;
	private static final Instant HISTORY = Instant.parse("2026-12-02T00:00:00Z");
	private static final Instant ACTIVITY = Instant.parse("2026-12-05T12:00:00Z");
	private static final String DAY_START = "2026-12-05T00:00:00Z";
	private static final String DAY_END = "2026-12-06T00:00:00Z";
	private static final String NEXT_DAY_END = "2026-12-07T00:00:00Z";

	@Autowired
	private FirstTouchMaintenance firstTouchMaintenance;

	@Autowired
	private QueryWindows queryWindows;

	private ActorPresenceService presence;
	private UUID readOnlyProjectId;

	/**
	 * Builds the presence service at the watermark's clock and seeds the project the read-only tests share.
	 */
	@BeforeAll
	void seedSharedProject() {
		presence = new ActorPresenceService(actorKinds, snapshots, backfill, packs, runner, queryProperties,
			ingestProperties, watermarkClock(), queryWindows, (resolvedProject, resolvedServer) -> Optional.empty());
		readOnlyProjectId = seedProject();
	}

	/**
	 * Creates a minecraft project with a published player kind, backfilled through the watermark's day.
	 *
	 * @return the project ID
	 */
	private UUID seedProject() {
		UUID projectId = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			RETENTION_DAYS, HISTORY, WATERMARK);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, RETENTION_DAYS, WATERMARK);
		return projectId;
	}

	@Test
	void retainedReachCountsDistinctActorsActiveInTheRange() {
		UUID projectId = seedProject();
		insertActivity(projectId, "actor-one", "player.join", "{}");
		insertActivity(projectId, "actor-two", "player.join", "{}");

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

		PresenceResult inRange = presence(projectId, "first_observed_count", DAY_START, DAY_END, "", "");
		PresenceResult afterRange = presence(projectId, "first_observed_count", DAY_END, NEXT_DAY_END, "", "");

		assertThat(inRange.firstObservedCount()).isEqualTo(2L);
		assertThat(afterRange.firstObservedCount()).isZero();
	}

	@Test
	void regressionRetainedReadsSpanHistoryOlderThanTheTimeRangeCap() {
		Instant olderHistory = Instant.parse("2025-09-01T00:00:00Z");
		Instant oldActivity = Instant.parse("2025-10-01T12:00:00Z");
		UUID projectId = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, activityNames, KIND,
			LONG_RETENTION_DAYS, olderHistory, WATERMARK);
		ActorKindFixtures.backfillActivityMonths(backfill, projectId, KIND, LONG_RETENTION_DAYS, WATERMARK);
		insertActivityAt(projectId, oldActivity, "old-actor", "player.join", "{}");
		insertActivityAt(projectId, oldActivity, "old-actor", "network.join",
			mapper.writeValueAsString(Map.of("join_host", "old.example")));
		firstTouchMaintenance.install(projectId);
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

	@Test
	void networkPresenceCombinesTouchingVisitsAtTheSameInstant() {
		UUID projectId = seedProject();
		long start = ACTIVITY.toEpochMilli();
		insertSession(projectId, SessionInterval.Scope.ACTOR, "", start, start + 1_000L);
		insertSession(projectId, SessionInterval.Scope.ACTOR, "", start + 1_000L, start + 2_000L);

		PresenceResult result = presence(projectId, "presence_series", DAY_START, DAY_END, "\"interval\":\"1h\",", "");

		assertThat(result.series().getFirst().peak()).isEqualTo(1L);
		assertThat(result.series().getFirst().peakTime()).isEqualTo(start);
	}

	@Test
	void regressionServerFilteredSeriesReportsThatServersPeak() {
		UUID projectId = seedProject();
		long start = ACTIVITY.toEpochMilli();
		insertSession(projectId, SessionInterval.Scope.PARTITION, "server-one", start, start + 3_600_000L);
		insertSession(projectId, SessionInterval.Scope.PARTITION, "server-one", start + 1_000L, start + 2_000L);

		PresenceResult result = presence(projectId, "presence_series", DAY_START, DAY_END, "\"interval\":\"1h\","
			+ "\"filters\":[{\"property\":\"server\",\"op\":\"eq\",\"value\":\"server-one\"}],", "");

		assertThat(result.series()).hasSize(1);
		assertThat(result.series().getFirst().peak()).isEqualTo(1L);
	}

	@Test
	void acquisitionBreakdownGroupsActorsByTheirFirstTouchValue() {
		UUID projectId = seedProject();
		insertEntrant(projectId, "actor-one", "first.example");
		insertEntrant(projectId, "actor-two", "second.example");
		firstTouchMaintenance.install(projectId);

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
		firstTouchMaintenance.install(projectId);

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

	private void insertSession(UUID projectId, SessionInterval.Scope scope, String serverId, long startMillis,
		long endMillis) {
		SessionRow row = new SessionRow(projectId, KIND, "actor-one", "backend", scope,
			serverId, 1L, false, startMillis, endMillis, endMillis, List.of(new Range(startMillis, endMillis)), List.of(),
			0L, SessionInterval.CloseReason.QUIT, false, false, false, Map.of(), RETENTION_DAYS);
		SessionFixtures.insertStoredSessions(client, List.of(row));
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
