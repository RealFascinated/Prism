package cc.fascinated.prism.analytics.actor.service.session.replay;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.topology.ActorScopeSessionTopology;
import cc.fascinated.prism.common.time.TimeRanges;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent.Role;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.PartitionSegment;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SessionReplayTests {

	private static final Path VECTORS = Path.of("../clients/test-vectors/actors.json");
	private static final UUID PROJECT_ID = UUID.fromString("5f1e0000-0000-4000-8000-00000000000a");
	private static final long DAY_MILLIS = 86_400_000L;
	private static final long T0 = 1767225600000L;
	private static final long WATERMARK = 1767312000000L;
	private static final long SECOND = 1000L;
	private static final long MINUTE = 60 * SECOND;
	private static final ActivityWindow ACTIVITY = new ActivityWindow("active_ms", "window_ms", 3_600_000L);
	private static final Stream PLAYER_STREAM = new Stream("backend", false, List.of("backend"), "player.join", "player.heartbeat",
		"player.quit", null, 60, new StreamKeys("server", null, 64, null, 300_000L, ACTIVITY));
	private static final ActorRules PLAYER_RULES = lifecycleRules(PLAYER_STREAM);
	private static final ActorRules WEB_RULES = new ActorRules(1, "web", "Web", Set.<ApiKeyKind>of(),
		new Identity("actor_id", ValueFormat.TEXT), Map.of(), null, Mode.INACTIVITY, null, 1800, List.of(), List.of(), null);

	/** The vector file pins every session case; each one runs through the replay and the generic topology. */
	@Test
	void everySessionVectorMatchesTheReplayAndTheActorScopeTopology() throws Exception {
		JsonNode root = JsonMapper.builder().build().readTree(Files.readString(VECTORS));
		for (JsonNode vectorCase : root.get("sessions")) {
			String caseName = vectorCase.get("name").asString();
			boolean web = "web".equals(vectorCase.get("kind").asString());
			ActorRules rules = web ? WEB_RULES : PLAYER_RULES;
			long watermark = vectorCase.get("watermark").longValue();
			Map<String, List<ReplayEvent>> eventsByActor = new TreeMap<>();
			for (JsonNode vectorEvent : vectorCase.get("events")) {
				eventsByActor.computeIfAbsent(vectorEvent.get("actor").asString(), (actor) -> new ArrayList<>())
					.add(toReplayEvent(vectorEvent, web));
			}
			Map<String, List<SessionReplay.Result>> resultsByActor = new TreeMap<>();
			Map<String, List<SessionInterval>> actualByActor = new TreeMap<>();
			for (Map.Entry<String, List<ReplayEvent>> entry : eventsByActor.entrySet()) {
				SessionReplay replay = new SessionReplay(rules, web ? null : PLAYER_STREAM);
				List<ReplayEvent> events = new ArrayList<>(entry.getValue());
				events.sort(ReplayEvent.ORDER);
				replay.feed(events);
				SessionReplay.Result result = replay.finish(watermark);
				actualByActor.put(entry.getKey(), result.sessions());
				resultsByActor.put(entry.getKey(), List.of(result));
			}
			JsonNode expected = vectorCase.get("expected");
			for (Map.Entry<String, List<SessionInterval>> entry : actualByActor.entrySet()) {
				List<JsonNode> expectedSessions = new ArrayList<>();
				for (JsonNode expectedSession : expected.get("sessions")) {
					if (expectedSession.get("actor").asString().equals(entry.getKey())) {
						expectedSessions.add(expectedSession);
					}
				}
				assertThat(entry.getValue()).as("%s sessions of %s", caseName, entry.getKey())
					.hasSameSizeAs(expectedSessions);
				for (int index = 0; index < expectedSessions.size(); index++) {
					assertSessionMatches(caseName, entry.getValue().get(index), expectedSessions.get(index));
				}
			}
			assertTopologyTotals(caseName, expected, resultsByActor, web);
		}
	}

	@Test
	void quitAtTheSameMillisecondAsAJoinClosesFirstAndTheJoinReconnectsWithinGrace() {
		List<SessionInterval> sessions = replay(PLAYER_RULES, List.of(
			join(T0, Map.of()), quit(T0 + MINUTE, Map.of()), join(T0 + MINUTE, Map.of()), quit(T0 + 2 * MINUTE, Map.of())));
		assertThat(sessions).hasSize(1);
		assertThat(sessions.getFirst().connectedRanges()).containsExactly(new Range(T0, T0 + 2 * MINUTE));
	}

	@Test
	void joinAndQuitAtTheSameMillisecondCountTheQuitAsOrphan() {
		SessionReplay replay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		replay.feed(sorted(List.of(join(T0, Map.of()), quit(T0, Map.of()))));
		SessionReplay.Result result = replay.finish(WATERMARK);
		assertThat(result.counts().orphanQuits()).isEqualTo(1);
		assertThat(result.sessions()).singleElement()
			.satisfies((session) -> assertThat(session.closeReason()).isEqualTo(CloseReason.IDLE));
	}

	@Test
	void movesAtTheSameTimeResolveTheSamePartitionInBothOrders() {
		Stream stream = new Stream("proxy", true, List.of("proxy"), "join", null, "quit", "move", 0,
			new StreamKeys("server", null, 64, null, 0L, null));
		ActorRules rules = lifecycleRules(stream);
		ReplayEvent joined = join(T0, Map.of("server", "initial"));
		long movedAt = T0 + SECOND;
		long watermark = movedAt + SECOND;
		ReplayEvent firstMove = replayEvent(movedAt, movedAt, Role.MOVE, "server-a", Map.of("server", "b"));
		ReplayEvent secondMove = replayEvent(movedAt, movedAt, Role.MOVE, "server-a", Map.of("server", "a"));
		List<ReplayEvent> forward = List.of(joined, firstMove, firstMove, secondMove);
		for (List<ReplayEvent> input : List.of(forward, forward.reversed())) {
			SessionReplay replay = new SessionReplay(rules, stream);
			replay.feed(sorted(input));
			SessionReplay.Result result = replay.finish(watermark);
			List<PartitionSegment> segments = result.sessions().getFirst().partitionSegments();
			assertThat(segments.getLast()).isEqualTo(new PartitionSegment("b", movedAt, watermark));
			assertThat(result.counts().ambiguousTies()).isEqualTo(2);
		}
	}

	@Test
	void repeatedJoinAtTheSameMillisecondLeavesAZeroLengthSessionAndCountsTheTie() {
		SessionReplay replay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		replay.feed(sorted(List.of(join(T0, Map.of("server", "a")), join(T0, Map.of("server", "b")))));
		SessionReplay.Result result = replay.finish(T0 + SECOND);
		assertThat(result.counts().ambiguousTies()).isEqualTo(1);
		assertThat(result.sessions().getFirst().endAt() - result.sessions().getFirst().startAt()).isZero();
		assertThat(result.sessions().getFirst().connectedRanges()).isEmpty();
		assertThat(result.sessions().getFirst().closeReason()).isEqualTo(CloseReason.NEXT_JOIN);
	}

	@Test
	void silenceOfLessThanTheIdleTimeoutIsNextJoinAndExactlyItIsIdle() {
		List<SessionInterval> nextJoin = replay(PLAYER_RULES, List.of(join(T0, Map.of()), heartbeat(T0 + 100 * SECOND),
			join(T0 + 200 * SECOND, Map.of())));
		assertThat(nextJoin.getFirst().closeReason()).isEqualTo(CloseReason.NEXT_JOIN);
		assertThat(nextJoin.getFirst().endAt()).isEqualTo(T0 + 100 * SECOND);

		List<SessionInterval> idle = replay(PLAYER_RULES, List.of(join(T0, Map.of()), heartbeat(T0 + 100 * SECOND),
			join(T0 + 250 * SECOND, Map.of())));
		assertThat(idle.getFirst().closeReason()).isEqualTo(CloseReason.IDLE);
		assertThat(idle.getFirst().endAt()).isEqualTo(T0 + 100 * SECOND);

		List<SessionInterval> continued = replay(PLAYER_RULES, List.of(join(T0, Map.of()),
			heartbeat(T0 + 20 * MINUTE), quit(T0 + 21 * MINUTE, Map.of())));
		assertThat(continued).singleElement().satisfies((session) -> {
			assertThat(session.closeReason()).isEqualTo(CloseReason.QUIT);
			assertThat(TimeRanges.totalLength(session.connectedRanges())).isEqualTo(21 * MINUTE);
		});
	}

	@Test
	void quitStaysPendingUntilTheGraceHasPassed() {
		SessionReplay pendingReplay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		pendingReplay.feed(List.of(join(T0, Map.of()), quit(T0 + MINUTE, Map.of())));
		SessionInterval pending = pendingReplay.finish(T0 + MINUTE + 30 * SECOND).sessions().getFirst();
		assertThat(pending.closeReason()).isEqualTo(CloseReason.PENDING);
		assertThat(pending.isIncomplete()).isTrue();
		assertThat(pending.endAt()).isEqualTo(T0 + MINUTE);

		SessionReplay settledReplay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		settledReplay.feed(List.of(join(T0, Map.of()), quit(T0 + MINUTE, Map.of())));
		assertThat(settledReplay.finish(T0 + 3 * MINUTE).sessions().getFirst().closeReason())
			.isEqualTo(CloseReason.QUIT);
	}

	@Test
	void pagesCutAnywhereGiveTheSameSessions() {
		List<ReplayEvent> events = sorted(playerEvents(T0, T0 + 10 * MINUTE, T0 + 10 * MINUTE + 30 * SECOND, T0 + 20 * MINUTE));
		SessionReplay whole = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		whole.feed(events);
		SessionReplay paged = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		for (ReplayEvent event : events) {
			paged.feed(List.of(event));
		}
		assertThat(paged.finish(WATERMARK).sessions()).isEqualTo(whole.finish(WATERMARK).sessions());

		List<ReplayEvent> reconnect = sorted(List.of(join(T0, Map.of()), quit(T0 + MINUTE, Map.of()),
			join(T0 + MINUTE + 30 * SECOND, Map.of()), quit(T0 + 3 * MINUTE, Map.of())));
		SessionReplay reconnectPaged = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		for (ReplayEvent event : reconnect) {
			reconnectPaged.feed(List.of(event));
		}
		assertThat(reconnectPaged.finish(WATERMARK).sessions()).singleElement()
			.satisfies((session) -> assertThat(session.connectedRanges()).hasSize(2));
	}

	@Test
	void orphanHeartbeatStartsCensoredCoverageAndALaterJoinRepairsTheRest() {
		SessionReplay replay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		replay.feed(List.of(heartbeat(T0), join(T0 + 10 * MINUTE, Map.of()), quit(T0 + 11 * MINUTE, Map.of())));
		SessionReplay.Result result = replay.finish(WATERMARK);
		assertThat(result.sessions()).hasSize(2);
		assertThat(result.sessions().getFirst().leftCensored()).isTrue();
		assertThat(result.sessions().getFirst().closeReason()).isEqualTo(CloseReason.IDLE);
		assertThat(result.sessions().get(1).leftCensored()).isFalse();
	}

	@Test
	void openSessionExtendsOnlyToTheWatermark() {
		SessionReplay replay = new SessionReplay(PLAYER_RULES, PLAYER_STREAM);
		replay.feed(List.of(join(T0, Map.of()), heartbeat(T0 + MINUTE)));
		SessionInterval open = replay.finish(T0 + 2 * MINUTE).sessions().getFirst();
		assertThat(open.closeReason()).isEqualTo(CloseReason.OPEN);
		assertThat(open.endAt()).isEqualTo(T0 + 2 * MINUTE);
		assertThat(open.isEstimated()).isTrue();
	}

	@Test
	void rangeArithmeticCountsOverlapsOnce() {
		List<Range> covered = TimeRanges.normalize(List.of(new Range(0, 10), new Range(10, 20), new Range(5, 8)));
		assertThat(covered).containsExactly(new Range(0, 20));
		assertThat(TimeRanges.subtract(List.of(new Range(15, 30)), covered)).containsExactly(new Range(20, 30));
		assertThat(TimeRanges.intersect(List.of(new Range(0, 5)), List.of(new Range(5, 9)))).isEmpty();
	}

	@Test
	void partitionSegmentsFollowEverySwitchOfAStreamThatMovesPartitions() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			switchEvent(T0 + MINUTE, Map.of("destination", "lobby-b")),
			switchEvent(T0 + 2 * MINUTE, Map.of("destination", "lobby-c")),
			quit(T0 + 3 * MINUTE, Map.of("origin", "lobby-c"))));
		assertThat(sessions).hasSize(1);
		assertThat(sessions.getFirst().partitionSegments()).containsExactly(
			new PartitionSegment("lobby-a", T0, T0 + MINUTE),
			new PartitionSegment("lobby-b", T0 + MINUTE, T0 + 2 * MINUTE),
			new PartitionSegment("lobby-c", T0 + 2 * MINUTE, T0 + 3 * MINUTE));
	}

	@Test
	void switchWithoutADestinationLeavesTheOldPartitionForAnUnknownOne() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			switchEvent(T0 + MINUTE, Map.of()),
			quit(T0 + 2 * MINUTE, Map.of())));
		assertThat(sessions.getFirst().partitionSegments()).containsExactly(
			new PartitionSegment("lobby-a", T0, T0 + MINUTE),
			new PartitionSegment("", T0 + MINUTE, T0 + 2 * MINUTE));
	}

	@Test
	void switchAtTheQuitTimeIsAfterTheQuitAndLeavesNoSegment() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			switchEvent(T0 + MINUTE, Map.of("destination", "lobby-b")),
			quit(T0 + MINUTE, Map.of("origin", "lobby-a"))));
		assertThat(sessions.getFirst().partitionSegments())
			.containsExactly(new PartitionSegment("lobby-a", T0, T0 + MINUTE));
	}

	@Test
	void reconnectWithinGraceContinuesTheSegmentTimelineOnTheNewPartition() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			quit(T0 + MINUTE, Map.of("origin", "lobby-a")),
			reportedBy("proxy-b", join(T0 + MINUTE + 5 * SECOND, Map.of("destination", "lobby-b"))),
			reportedBy("proxy-b", quit(T0 + 2 * MINUTE, Map.of("origin", "lobby-b")))));
		assertThat(sessions).hasSize(1);
		assertThat(sessions.getFirst().partitionSegments()).containsExactly(
			new PartitionSegment("lobby-a", T0, T0 + MINUTE),
			new PartitionSegment("lobby-b", T0 + MINUTE + 5 * SECOND, T0 + 2 * MINUTE));
	}

	@Test
	void regressionQuitFromAnotherReporterLeavesTheOpenSessionRunning() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			reportedBy("proxy-b", join(T0 + MINUTE, Map.of("destination", "lobby-b"))),
			switchEvent(T0 + 2 * MINUTE, Map.of("destination", "lobby-c")),
			quit(T0 + 2 * MINUTE, Map.of("origin", "lobby-a")),
			reportedBy("proxy-b", heartbeat(T0 + 3 * MINUTE)),
			reportedBy("proxy-b", quit(T0 + 4 * MINUTE, Map.of("origin", "lobby-b")))));
		assertThat(sessions).hasSize(2);
		assertThat(sessions.getLast().endAt()).isEqualTo(T0 + 4 * MINUTE);
		assertThat(sessions.getLast().partitionSegments())
			.containsExactly(new PartitionSegment("lobby-b", T0 + MINUTE, T0 + 4 * MINUTE));
	}

	@Test
	void regressionOlderConnectionIsCountedAgainWhenTheNewerReporterQuits() {
		List<SessionInterval> sessions = replayStream(movingStream(), List.of(
			join(T0, Map.of("destination", "lobby-a")),
			reportedBy("proxy-b", join(T0 + MINUTE, Map.of("destination", "lobby-b"))),
			switchEvent(T0 + 2 * MINUTE, Map.of("destination", "lobby-c")),
			reportedBy("proxy-b", quit(T0 + 3 * MINUTE, Map.of("origin", "lobby-b"))),
			heartbeat(T0 + 3 * MINUTE + 20 * SECOND),
			quit(T0 + 5 * MINUTE, Map.of("origin", "lobby-c"))));
		assertThat(sessions).hasSize(2);
		assertThat(sessions.getLast().connectedRanges()).containsExactly(new Range(T0 + MINUTE, T0 + 5 * MINUTE));
		assertThat(sessions.getLast().partitionSegments()).containsExactly(
			new PartitionSegment("lobby-b", T0 + MINUTE, T0 + 3 * MINUTE),
			new PartitionSegment("lobby-c", T0 + 3 * MINUTE, T0 + 5 * MINUTE));
	}

	@Test
	void olderReporterThatQuitOrFellSilentDoesNotReviveTheEndedSession() {
		List<ReplayEvent> quitWhileDisplaced = List.of(
			join(T0, Map.of("destination", "lobby-a")),
			reportedBy("proxy-b", join(T0 + MINUTE, Map.of("destination", "lobby-b"))),
			quit(T0 + 2 * MINUTE, Map.of("origin", "lobby-a")),
			reportedBy("proxy-b", quit(T0 + 3 * MINUTE, Map.of("origin", "lobby-b"))),
			heartbeat(T0 + 3 * MINUTE + 10 * SECOND));
		List<ReplayEvent> silentWhileDisplaced = List.of(
			join(T0, Map.of("destination", "lobby-a")),
			reportedBy("proxy-b", join(T0 + MINUTE, Map.of("destination", "lobby-b"))),
			reportedBy("proxy-b", quit(T0 + 3 * MINUTE, Map.of("origin", "lobby-b"))),
			heartbeat(T0 + 4 * MINUTE));
		for (List<ReplayEvent> events : List.of(quitWhileDisplaced, silentWhileDisplaced)) {
			assertThat(replayStream(movingStream(), events)).hasSize(2)
				.last().satisfies((session) -> assertThat(session.endAt()).isEqualTo(T0 + 3 * MINUTE));
		}
	}

	@Test
	void regressionActivityReportedOnQuitIsCounted() {
		List<SessionInterval> sessions = replay(PLAYER_RULES, List.of(
			join(T0, Map.of()),
			heartbeat(T0 + 30 * SECOND, Map.of("window_ms", 30 * SECOND, "active_ms", 30 * SECOND)),
			quit(T0 + 50 * SECOND, Map.of("window_ms", 20 * SECOND, "active_ms", 15 * SECOND))));
		assertThat(sessions).singleElement()
			.satisfies((session) -> assertThat(TimeRanges.totalLength(session.activeRanges())).isEqualTo(45 * SECOND));
	}

	private static List<SessionInterval> replayStream(Stream stream, List<ReplayEvent> events) {
		SessionReplay replay = new SessionReplay(lifecycleRules(stream), stream);
		replay.feed(sorted(events));
		return replay.finish(WATERMARK).sessions();
	}

	private static Stream movingStream() {
		return new Stream("network", true, List.of("proxy"), "session.open", null, "session.close", "session.move", 60,
			new StreamKeys("destination", "origin", 64, null, 300_000L, null));
	}

	private static List<SessionInterval> replay(ActorRules rules, List<ReplayEvent> events) {
		SessionReplay replay = new SessionReplay(rules, rules.mode() == Mode.LIFECYCLE ? PLAYER_STREAM : null);
		replay.feed(sorted(events));
		return replay.finish(WATERMARK).sessions();
	}

	private static List<ReplayEvent> sorted(List<ReplayEvent> events) {
		List<ReplayEvent> copy = new ArrayList<>(events);
		copy.sort(ReplayEvent.ORDER);
		return copy;
	}

	private static List<ReplayEvent> playerEvents(long joinAt, long quitAt, long reconnectAt, long secondQuitAt) {
		return List.of(join(joinAt, Map.of()), quit(quitAt, Map.of()), join(reconnectAt, Map.of()),
			quit(secondQuitAt, Map.of()));
	}

	private static ReplayEvent replayEvent(long at, long receivedAt, Role role, String reporter, Map<String, Object> properties) {
		return new ReplayEvent(at, receivedAt, 0, role, reporter,
			(String) properties.getOrDefault("destination", properties.get("server")), (Long) properties.get("rejoin_grace_ms"),
			(Long) properties.get("active_ms"), (Long) properties.get("window_ms"));
	}

	private static ReplayEvent join(long at, Map<String, Object> properties) {
		return replayEvent(at, at + SECOND, Role.JOIN, "server-a", properties);
	}

	private static ReplayEvent quit(long at, Map<String, Object> properties) {
		return replayEvent(at, at + SECOND, Role.QUIT, "server-a", properties);
	}

	private static ReplayEvent reportedBy(String reporter, ReplayEvent event) {
		return new ReplayEvent(event.at(), event.receivedAt(), 0, event.role(), reporter, event.partitionTo(), event.graceMillis(),
			event.activeMillis(), event.windowMillis());
	}

	private static ReplayEvent heartbeat(long at) {
		return heartbeat(at, Map.of());
	}

	private static ReplayEvent heartbeat(long at, Map<String, Object> properties) {
		return replayEvent(at, at + SECOND, Role.HEARTBEAT, "server-a", properties);
	}

	private static ReplayEvent switchEvent(long at, Map<String, Object> properties) {
		return replayEvent(at, at + SECOND, Role.MOVE, "server-a", properties);
	}

	private static ActorRules lifecycleRules(Stream stream) {
		return new ActorRules(1, "player", "Player", Set.<ApiKeyKind>of(), new Identity("actor_id", ValueFormat.TEXT),
			Map.of(), "server", Mode.LIFECYCLE, List.of(stream), null, List.of(), List.of(), null);
	}

	private static ReplayEvent toReplayEvent(JsonNode vectorEvent, boolean web) {
		String name = vectorEvent.get("name").asString();
		Role role;
		if (web) {
			role = Role.EVIDENCE;
		} else if (name.equals("player.join")) {
			role = Role.JOIN;
		} else if (name.equals("player.quit")) {
			role = Role.QUIT;
		} else {
			role = Role.HEARTBEAT;
		}
		String partition = vectorEvent.has("partition") ? vectorEvent.get("partition").asString() : "";
		Map<String, Object> properties = new HashMap<>();
		if (vectorEvent.has("properties")) {
			for (Map.Entry<String, JsonNode> property : vectorEvent.get("properties").properties()) {
				properties.put(property.getKey(), property.getValue().longValue());
			}
		}
		return replayEvent(vectorEvent.get("at").longValue(), vectorEvent.get("received").longValue(), role,
			partition, properties);
	}

	private static void assertSessionMatches(String caseName, SessionInterval actual, JsonNode expected) {
		String label = caseName + " " + expected.get("actor").asString() + " " + actual.startAt();
		assertThat(actual.partitionKey()).as(label).isEqualTo(expected.has("partition")
			? expected.get("partition").asString() : "");
		assertThat(actual.startAt()).as(label).isEqualTo(expected.get("startAt").longValue());
		assertThat(actual.endAt()).as(label).isEqualTo(expected.get("endAt").longValue());
		assertThat(actual.endAt() - actual.startAt()).as(label).isEqualTo(expected.get("spanMs").longValue());
		assertThat(actual.leftCensored()).as(label).isFalse();
		JsonNode reason = expected.get("reason");
		CloseReason expectedReason = reason.isNull() ? CloseReason.OPEN : CloseReason.valueOf(reason.asString().toUpperCase());
		assertThat(actual.closeReason()).as(label).isEqualTo(expectedReason);
		assertThat(actual.closeReason() != CloseReason.OPEN).as(label).isEqualTo(expected.get("closed").asBoolean());
		if (expected.has("connectedRanges")) {
			assertThat(actual.connectedRanges()).as(label).containsExactlyElementsOf(ranges(expected.get("connectedRanges")));
			assertThat(TimeRanges.totalLength(actual.connectedRanges())).as(label).isEqualTo(expected.get("connectedMs").longValue());
		}
		if (expected.has("activeRanges")) {
			assertThat(actual.activeRanges()).as(label).containsExactlyElementsOf(ranges(expected.get("activeRanges")));
			assertThat(TimeRanges.totalLength(actual.activeRanges())).as(label).isEqualTo(expected.get("activeMs").longValue());
		}
		assertThat(TimeRanges.totalLength(actual.activeRanges())).as(label).isLessThanOrEqualTo(TimeRanges.totalLength(actual.connectedRanges()));
		assertThat(TimeRanges.totalLength(actual.connectedRanges())).as(label).isLessThanOrEqualTo(actual.endAt() - actual.startAt());
		if (expected.has("connectedByDay")) {
			Map<String, Long> byDay = new TreeMap<>();
			for (Range range : actual.connectedRanges()) {
				addPerDay(byDay, range);
			}
			Map<String, Long> expectedByDay = new TreeMap<>();
			for (Map.Entry<String, JsonNode> day : expected.get("connectedByDay").properties()) {
				expectedByDay.put(day.getKey(), day.getValue().longValue());
			}
			assertThat(byDay).as(label).isEqualTo(expectedByDay);
		}
	}

	private static void assertTopologyTotals(String caseName, JsonNode expected,
		Map<String, List<SessionReplay.Result>> resultsByActor, boolean web) {
		ActorRules rules = web ? WEB_RULES : PLAYER_RULES;
		if (expected.has("actorConnectedMs")) {
			for (Map.Entry<String, JsonNode> actor : expected.get("actorConnectedMs").properties()) {
				List<SessionInterval> actorScope = new ActorScopeSessionTopology()
					.build(PROJECT_ID, rules, resultsByActor.get(actor.getKey()));
				long total = actorScope.stream().mapToLong((session) -> TimeRanges.totalLength(session.connectedRanges())).sum();
				assertThat(total).as("%s actor %s connected", caseName, actor.getKey())
					.isEqualTo(actor.getValue().longValue());
			}
		}
		if (expected.has("partitionConnectedMs")) {
			Map<String, Long> totals = new TreeMap<>();
			for (List<SessionReplay.Result> results : resultsByActor.values()) {
				for (SessionReplay.Result result : results) {
					for (SessionInterval session : result.sessions()) {
						totals.merge(session.partitionKey(), TimeRanges.totalLength(session.connectedRanges()), Long::sum);
					}
				}
			}
			for (Map.Entry<String, JsonNode> partition : expected.get("partitionConnectedMs").properties()) {
				assertThat(totals.get(partition.getKey())).as("%s partition %s", caseName, partition.getKey())
					.isEqualTo(partition.getValue().longValue());
			}
		}
	}

	private static List<Range> ranges(JsonNode pairs) {
		List<Range> ranges = new ArrayList<>();
		for (JsonNode pair : pairs) {
			ranges.add(new Range(pair.get(0).longValue(), pair.get(1).longValue()));
		}
		return ranges;
	}

	private static void addPerDay(Map<String, Long> byDay, Range range) {
		long start = range.start();
		while (start < range.end()) {
			long day = Math.floorDiv(start, DAY_MILLIS);
			long dayEnd = (day + 1) * DAY_MILLIS;
			long end = Math.min(range.end(), dayEnd);
			byDay.merge(LocalDate.ofEpochDay(day).toString(), end - start, Long::sum);
			start = end;
		}
	}
}
