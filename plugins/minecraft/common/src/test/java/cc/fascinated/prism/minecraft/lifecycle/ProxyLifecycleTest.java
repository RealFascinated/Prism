package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.minecraft.entry.EntryReporter;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class ProxyLifecycleTest {

	@Test
	void regressionEveryProxyPlayerEventCarriesThePlayerUuid() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		ProxyLifecycle lifecycle = new ProxyLifecycle(() -> destination, Duration.ofSeconds(60));
		UUID connectionId = UUID.randomUUID();
		var join = PluginHarness.proxyJoin(connectionId, null);
		try {
			lifecycle.join(new EntryReporter(), false, join);
			lifecycle.switchServer(join.playerUuid(), connectionId, join.playerName(), "lobby", "survival");
			lifecycle.quit(join.playerUuid(), connectionId, "disconnected");
		} finally {
			lifecycle.close();
		}

		List<String> names = destination.points.stream().map(Point::name).toList();
		Assertions.assertEquals(List.of("network.join", "network.switch", "network.quit"), names);
		for (Point point : destination.points) {
			Assertions.assertEquals(join.playerUuid().toString(), point.properties().get("player_uuid"), point.name());
		}
	}

	@Test
	void testJoinSendsPlayerNameTraitSnapshotOncePerConnection() {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		ProxyLifecycle lifecycle = new ProxyLifecycle(() -> destination, Duration.ofSeconds(60));
		UUID connectionId = UUID.randomUUID();
		var join = PluginHarness.proxyJoin(connectionId, null);
		EntryReporter reporter = new EntryReporter();
		try {
			lifecycle.join(reporter, false, join);
			lifecycle.join(reporter, false, join);
		} finally {
			lifecycle.close();
		}

		Assertions.assertEquals(1, destination.traitPoints.size());
		Point snapshot = destination.traitPoints.get(0);
		Assertions.assertEquals(join.playerUuid().toString(), snapshot.actor().id());
		Assertions.assertEquals("player", snapshot.actor().kind());
		Assertions.assertEquals("proxy", snapshot.properties().get("layer"));
		Assertions.assertEquals(join.playerName(), snapshot.properties().get("player_name"));
		Assertions.assertEquals(join.playerUuid().toString(), snapshot.properties().get("player_uuid"));
	}
}
