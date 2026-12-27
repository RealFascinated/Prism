package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.lifecycle.IdleActivitySource;
import cc.fascinated.prism.minecraft.config.PaperSessionsSection;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class BackendLifecycleTest {

	private static final UUID PLAYER_ID = UUID.fromString("0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192");

	private static BackendLifecycle open(PluginHarness.FakeDestination destination) {
		PaperSessionsSection sessions = new PaperSessionsSection();
		return new BackendLifecycle(() -> destination, new IdleActivitySource(sessions.afkTimeout), sessions.rejoinGrace,
			(actor) -> Map.of());
	}

	@Test
	void testJoinSendsPlayerJoinWithBackendLayerAndTraits() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = open(destination);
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
			Assertions.assertEquals(PLAYER_ID.toString(), join.actor().id());
			Assertions.assertEquals(1, destination.traitPoints.size());
			Assertions.assertEquals("backend", destination.traitPoints.get(0).properties().get("layer"));
			Assertions.assertEquals("Steve", destination.traitPoints.get(0).properties().get("player_name"));
			Assertions.assertEquals(PLAYER_ID.toString(), destination.traitPoints.get(0).properties().get("player_uuid"));
		} finally {
			lifecycle.close();
		}
	}

	@Test
	void regressionTraitSnapshotPlayerUuidCannotBeOverridden() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = open(destination);
		try {
			lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"),
				Map.of("player_uuid", "forged", "layer", "proxy"));
		} finally {
			lifecycle.close();
		}

		Assertions.assertEquals(PLAYER_ID.toString(), destination.traitPoints.get(0).properties().get("player_uuid"));
		Assertions.assertEquals("backend", destination.traitPoints.get(0).properties().get("layer"));
	}

	@Test
	void testQuitAndQuitAllSendTheReasonAndForgetThePlayer() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		BackendLifecycle lifecycle = open(destination);
		try {
			lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of());

			Assertions.assertTrue(lifecycle.quit(PLAYER_ID, "timed_out"));
			Assertions.assertEquals(0, lifecycle.joinedCount());
			Point quit = destination.points.get(destination.points.size() - 1);
			Assertions.assertEquals("player.quit", quit.name());
			Assertions.assertEquals("timed_out", quit.properties().get("reason"));
			Assertions.assertFalse(lifecycle.quit(PLAYER_ID, "kicked"));

			lifecycle.join(PLAYER_ID, "Steve", Map.of("world", "world", "game_version", "1.21.11"), Map.of());
			lifecycle.quitAll("disconnected");

			Assertions.assertEquals(0, lifecycle.joinedCount());
			Point quitAll = destination.points.get(destination.points.size() - 1);
			Assertions.assertEquals("disconnected", quitAll.properties().get("reason"));
		} finally {
			lifecycle.close();
		}
	}
}
