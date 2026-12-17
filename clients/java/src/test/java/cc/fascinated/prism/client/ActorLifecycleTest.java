package cc.fascinated.prism.client;

import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.IdleActivitySource;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActorLifecycleTest {

	private static final Actor PLAYER = new Actor("player", "0f8fad5b-d9cb-469f-a165-70867728950e");
	private static final Map<String, Object> JOIN_PROPERTIES = Map.of("player_name", "Steve");
	private static final Map<String, Object> SERVER = Map.of("server", "0190f0a8-0000-7000-8000-000000000001");

	private record Sent(Point point, ClientIp clientIp) {
	}

	private final AtomicLong nanos = new AtomicLong();
	private final AtomicBoolean accept = new AtomicBoolean(true);
	private final List<Sent> sent = new CopyOnWriteArrayList<>();
	private final List<ActorLifecycle> lifecycles = new ArrayList<>();

	@AfterEach
	void closeLifecycles() {
		lifecycles.forEach(ActorLifecycle::close);
	}

	private static long seconds(long value) {
		return Duration.ofSeconds(value).toNanos();
	}

	private ActorLifecycle lifecycle(LifecycleOptions options, IdleActivitySource source) {
		ActorLifecycle lifecycle = new ActorLifecycle((point, clientIp) -> {
			sent.add(new Sent(point, clientIp));
			return accept.get();
		}, options, source, nanos::get);
		lifecycles.add(lifecycle);
		return lifecycle;
	}

	private ActorLifecycle backend(Duration idleThreshold) {
		return lifecycle(LifecycleOptions.backend(SERVER), new IdleActivitySource(idleThreshold, nanos::get));
	}

	private List<Sent> eventsNamed(String name) {
		return sent.stream().filter((entry) -> entry.point().name().equals(name)).toList();
	}

	@Test
	void quittingAtTheThresholdCountsItWholly() {
		IdleActivitySource source = new IdleActivitySource(Duration.ofSeconds(60), nanos::get);
		ActorLifecycle lifecycle = lifecycle(LifecycleOptions.backend(SERVER), source);
		nanos.set(seconds(0));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		source.markActive(PLAYER);
		nanos.set(seconds(60));
		assertTrue(lifecycle.quit(PLAYER, "left"));
		Point quit = eventsNamed("player.quit").get(0).point();
		assertEquals(60_000L, quit.properties().get("window_ms"));
		assertEquals(60_000L, quit.properties().get("active_ms"));
	}

	@Test
	void oneMillisecondPastTheThresholdCountsOnlyTheThreshold() {
		IdleActivitySource source = new IdleActivitySource(Duration.ofSeconds(60), nanos::get);
		ActorLifecycle lifecycle = lifecycle(LifecycleOptions.backend(SERVER), source);
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		source.markActive(PLAYER);
		nanos.set(seconds(60) + 1_000_000L);
		assertTrue(lifecycle.quit(PLAYER, "left"));
		Point quit = eventsNamed("player.quit").get(0).point();
		assertEquals(60_001L, quit.properties().get("window_ms"));
		assertEquals(60_000L, quit.properties().get("active_ms"));
	}

	@Test
	void aPartialWindowIsClosedOnResume() {
		IdleActivitySource source = new IdleActivitySource(Duration.ofSeconds(5), nanos::get);
		ActorLifecycle lifecycle = lifecycle(LifecycleOptions.backend(SERVER), source);
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		source.markActive(PLAYER);
		nanos.set(seconds(10));
		lifecycle.heartbeatRound();
		nanos.set(seconds(30));
		source.markActive(PLAYER);
		nanos.set(seconds(40));
		assertTrue(lifecycle.quit(PLAYER, "left"));

		List<Sent> heartbeats = eventsNamed("player.heartbeat");
		assertEquals(5_000L, heartbeats.get(0).point().properties().get("active_ms"));
		assertEquals(10_000L, heartbeats.get(0).point().properties().get("window_ms"));
		Point quit = eventsNamed("player.quit").get(0).point();
		assertEquals(30_000L, quit.properties().get("window_ms"));
		assertEquals(5_000L, quit.properties().get("active_ms"));
	}

	@Test
	void aLongStallIsSplitIntoWindowsOfAtMostFiveMinutes() {
		IdleActivitySource source = new IdleActivitySource(Duration.ofSeconds(60), nanos::get);
		ActorLifecycle lifecycle = lifecycle(LifecycleOptions.backend(SERVER), source);
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		source.markActive(PLAYER);
		nanos.set(seconds(700));
		assertTrue(lifecycle.quit(PLAYER, "left"));

		List<Sent> heartbeats = eventsNamed("player.heartbeat");
		assertEquals(2, heartbeats.size());
		assertEquals(300_000L, heartbeats.get(0).point().properties().get("window_ms"));
		assertEquals(60_000L, heartbeats.get(0).point().properties().get("active_ms"));
		assertEquals(300_000L, heartbeats.get(1).point().properties().get("window_ms"));
		assertEquals(0L, heartbeats.get(1).point().properties().get("active_ms"));
		Point quit = eventsNamed("player.quit").get(0).point();
		assertEquals(100_000L, quit.properties().get("window_ms"));
		assertEquals(0L, quit.properties().get("active_ms"));
	}

	@Test
	void aQuitWithoutAJoinIsRefusedAndSendsNothing() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertFalse(lifecycle.quit(PLAYER, "left"));
		assertTrue(sent.isEmpty());
	}

	@Test
	void aSecondQuitIsRefused() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertTrue(lifecycle.quit(PLAYER, "left"));
		assertFalse(lifecycle.quit(PLAYER, "left"));
		assertEquals(1, eventsNamed("player.quit").size());
	}

	@Test
	void aDuplicateJoinIsRefused() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertFalse(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertEquals(1, eventsNamed("player.join").size());
	}

	@Test
	void aRejoinAfterQuitStartsANewVisitAndKeepsEveryEvent() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertTrue(lifecycle.quit(PLAYER, "left"));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertEquals(2, eventsNamed("player.join").size());
	}

	@Test
	void theRejoinGraceIsFrozenIntoEachJoinAndMayBeZeroOrFiveMinutes() {
		ActorLifecycle none = lifecycle(new LifecycleOptions("player.join", "player.heartbeat", "player.quit", SERVER,
			Duration.ofSeconds(30), Duration.ZERO, false), new IdleActivitySource(Duration.ofSeconds(60), nanos::get));
		assertTrue(none.join(PLAYER, JOIN_PROPERTIES));
		assertEquals(0L, sent.get(0).point().properties().get("rejoin_grace_ms"));

		ActorLifecycle longest = lifecycle(new LifecycleOptions("player.join", "player.heartbeat", "player.quit", SERVER,
			Duration.ofSeconds(30), Duration.ofMinutes(5), false), new IdleActivitySource(Duration.ofSeconds(60), nanos::get));
		assertTrue(longest.join(new Actor("player", "other"), JOIN_PROPERTIES));
		assertEquals(300_000L, sent.get(1).point().properties().get("rejoin_grace_ms"));

		assertThrows(IllegalArgumentException.class, () -> new LifecycleOptions("player.join", "player.heartbeat", "player.quit", SERVER,
			Duration.ofSeconds(30), Duration.ofMinutes(6), false));
	}

	@Test
	void everyPlayerEventCarriesThePlayerNameAndTheServer() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		lifecycle.heartbeatRound();
		assertTrue(lifecycle.quit(PLAYER, "left"));
		assertEquals(3, sent.size());
		for (Sent entry : sent) {
			assertEquals("Steve", entry.point().properties().get("player_name"));
			assertEquals(SERVER.get("server"), entry.point().properties().get("server"));
		}
	}

	@Test
	void theProtectedContextCannotBeOverriddenByTheCaller() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		Map<String, Object> properties = Map.of("player_name", "Steve", "server", "forged");
		assertTrue(lifecycle.join(PLAYER, properties));
		assertEquals(SERVER.get("server"), sent.get(0).point().properties().get("server"));
	}

	@Test
	void aJoinNeedsAPlayerName() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertThrows(IllegalArgumentException.class, () -> lifecycle.join(PLAYER, Map.of()));
	}

	@Test
	void aRefusedJoinLeavesTheActorUnjoinedSoItCanJoinLater() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		accept.set(false);
		assertFalse(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		accept.set(true);
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
	}

	@Test
	void closingQuitsEveryOpenActorAndRefusesNewJoins() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		Actor second = new Actor("player", "second");
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertTrue(lifecycle.join(second, Map.of("player_name", "Alex")));
		lifecycle.close();
		assertEquals(2, eventsNamed("player.quit").size());
		assertEquals(List.of("shutdown", "shutdown"),
			eventsNamed("player.quit").stream().map((entry) -> entry.point().properties().get("reason")).toList());
		assertFalse(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertFalse(lifecycle.heartbeat(PLAYER, 1, 0));
	}

	@Test
	void theAddressTravelsOnlyOnTheJoin() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		ClientIp address = new ClientIp("203.0.113.7");
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES, address));
		lifecycle.heartbeatRound();
		assertTrue(lifecycle.quit(PLAYER, "left"));
		assertEquals(address, sent.get(0).clientIp());
		assertNull(sent.get(1).clientIp());
		assertNull(sent.get(2).clientIp());
		assertFalse(sent.get(1).point().properties().containsKey("client_ip"));
	}

	@Test
	void networkModeSendsPresenceWithoutInventedActiveTime() {
		ActorLifecycle lifecycle = lifecycle(LifecycleOptions.network(SERVER), null);
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		nanos.set(seconds(30));
		lifecycle.heartbeatRound();
		assertTrue(lifecycle.quit(PLAYER, "left"));
		assertEquals(3, sent.size());
		assertEquals("network.join", sent.get(0).point().name());
		for (Sent entry : sent.subList(1, 3)) {
			assertFalse(entry.point().properties().containsKey("window_ms"));
			assertFalse(entry.point().properties().containsKey("active_ms"));
		}
	}

	@Test
	void aBackendLifecycleWithoutAnActivitySourceIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> lifecycle(LifecycleOptions.backend(SERVER), null));
	}

	@Test
	void aManualHeartbeatMustBeWithinTheWindowLimits() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertThrows(IllegalArgumentException.class, () -> lifecycle.heartbeat(PLAYER, 10, 11));
		assertThrows(IllegalArgumentException.class, () -> lifecycle.heartbeat(PLAYER, 300_001, 0));
		assertTrue(lifecycle.heartbeat(PLAYER, 10, 10));
	}

	@Test
	void aQuitReasonIsCheckedBeforeItIsSent() {
		ActorLifecycle lifecycle = backend(Duration.ofSeconds(60));
		assertTrue(lifecycle.join(PLAYER, JOIN_PROPERTIES));
		assertThrows(IllegalArgumentException.class, () -> lifecycle.quit(PLAYER, "   "));
		assertThrows(IllegalArgumentException.class, () -> lifecycle.quit(PLAYER, "x".repeat(65)));
	}
}
