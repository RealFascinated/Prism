package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.minecraft.config.PluginSessions;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class BackendLifecycleTest {

	private static final UUID PLAYER_ID = UUID.fromString("0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192");

	@Test
	void testJoinSendsPlayerJoinWithBackendLayerAndTraits() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = new BackendLifecycle(destination, PluginSessions.DEFAULT);
		try {
			boolean joined = lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of("world", "world"));

			Assertions.assertTrue(joined);
			Assertions.assertEquals(1, lifecycle.joinedCount());
			Point join = destination.points.get(0);
			Assertions.assertEquals("player.join", join.name());
			Assertions.assertEquals("backend", join.properties().get("layer"));
			Assertions.assertEquals("Steve", join.properties().get("player_name"));
			Assertions.assertEquals("world", join.properties().get("world"));
			Assertions.assertEquals("1.21.11", join.properties().get("game_version"));
			Assertions.assertEquals(PluginSessions.DEFAULT.rejoinGrace().toMillis(), join.properties().get("rejoin_grace_ms"));
			Assertions.assertEquals(PLAYER_ID.toString(), join.actor().id());
			Assertions.assertEquals("player", join.actor().kind());
			Assertions.assertEquals(1, destination.traitPoints.size());
		} finally {
			lifecycle.close();
		}
	}

	@Test
	void testSecondJoinOfTheSamePlayerIsRefused() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = new BackendLifecycle(destination, PluginSessions.DEFAULT);
		try {
			Assertions.assertTrue(lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of()));
			Assertions.assertFalse(lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of()));
			Assertions.assertEquals(1, destination.points.size());
		} finally {
			lifecycle.close();
		}
	}

	@Test
	void testQuitSendsReasonAndForgetsThePlayer() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = new BackendLifecycle(destination, PluginSessions.DEFAULT);
		try {
			lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of());

			Assertions.assertTrue(lifecycle.quit(PLAYER_ID, "timed_out"));
			Assertions.assertEquals(0, lifecycle.joinedCount());
			Point quit = destination.points.get(destination.points.size() - 1);
			Assertions.assertEquals("player.quit", quit.name());
			Assertions.assertEquals("timed_out", quit.properties().get("reason"));
			Assertions.assertFalse(lifecycle.quit(PLAYER_ID, "kicked"));
		} finally {
			lifecycle.close();
		}
	}

	@Test
	void testQuitAllUsesTheGivenReason() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = new BackendLifecycle(destination, PluginSessions.DEFAULT);
		try {
			lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of());

			lifecycle.quitAll("disconnected");

			Assertions.assertEquals(0, lifecycle.joinedCount());
			Point quit = destination.points.get(destination.points.size() - 1);
			Assertions.assertEquals("disconnected", quit.properties().get("reason"));
		} finally {
			lifecycle.close();
		}
	}
}
