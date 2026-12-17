package cc.fascinated.prism.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.minecraft.config.PaperSessionsSection;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.EntryReporter;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReportingMatrixTest {

	private static final UUID CONNECTION_ID = UUID.fromString("0190f2a4-0000-7d2a-8b3c-4d5e6f708001");
	private static final UUID PLAYER_ID = UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab");
	private static final String PLAYER_NAME = "Prefix_PlayerOne";
	private static final int BACKEND_COUNT = 3;

	/**
	 * A player entering through a proxy, switching twice and visiting three backends keeps exactly one network.join.
	 * Every backend reports only its own player.* events, and none of them carries the entry-only properties.
	 */
	@Test
	void oneEntrySurvivesTwoSwitchesAndThreeBackendJoins() {
		PluginHarness.FakeDestination proxy = new PluginHarness.FakeDestination(null, null, null);
		EntryReporter reporter = new EntryReporter();
		EntryJoin entry = PluginHarness.proxyJoin(CONNECTION_ID, PluginHarness.CLIENT_ADDRESS);
		assertTrue(reporter.report(proxy, true, entry));
		assertFalse(reporter.report(proxy, true, entry));

		List<BackendLifecycle> lifecycles = new ArrayList<>();
		List<PluginHarness.FakeDestination> backends = new ArrayList<>();
		try {
			for (int backend = 0; backend < BACKEND_COUNT; backend++) {
				PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
				BackendLifecycle lifecycle = new BackendLifecycle(destination, new PaperSessionsSection(), (actor) -> Map.of());
				lifecycles.add(lifecycle);
				backends.add(destination);
				assertTrue(lifecycle.join(PLAYER_ID, PLAYER_NAME, Map.of("world", "world", "game_version", "1.21.11"), Map.of()));
			}
		} finally {
			lifecycles.forEach(BackendLifecycle::close);
		}

		List<Point> entries = proxy.points.stream().filter((point) -> point.name().equals("network.join")).toList();
		assertEquals(1, entries.size());
		assertEquals("proxy", entries.get(0).properties().get("layer"));
		assertEquals("lobby", entries.get(0).properties().get("to_server"));
		assertTrue(proxy.points.stream().noneMatch((point) -> point.name().startsWith("player.")));

		for (PluginHarness.FakeDestination backend : backends) {
			List<Point> joins = backend.points.stream().filter((point) -> point.name().equals("player.join")).toList();
			assertEquals(1, joins.size());
			assertEquals("backend", joins.get(0).properties().get("layer"));
			assertEquals(PLAYER_ID.toString(), joins.get(0).actor().id());
			assertTrue(backend.points.stream().noneMatch((point) -> point.name().startsWith("network.")));
			assertFalse(joins.get(0).properties().containsKey("join_host"));
			assertFalse(joins.get(0).properties().containsKey("platform"));
			assertFalse(joins.get(0).properties().containsKey("client_ip"));
		}
	}

	/**
	 * Only a platform the pack defines reaches the entry. Anything else is dropped rather than sent as a free value.
	 *
	 * @param platform the platform the entry owner detected, or empty when it could not
	 * @param expectedPlatform the value that must be sent, or empty when none is
	 */
	@Test
	void entryCarriesTheProtocolVersionAndBrandOnlyWhenTheyAreKnown() {
		PluginHarness.FakeDestination known = new PluginHarness.FakeDestination(null, null, null);
		PluginHarness.FakeDestination unknown = new PluginHarness.FakeDestination(null, null, null);
		EntryJoin withVersion = new EntryJoin(CONNECTION_ID, PLAYER_ID, PLAYER_NAME, EntryJoin.Layer.PROXY, 60_000L, "lobby", null,
			"java", null, OptionalInt.of(767), "vanilla");
		EntryJoin withoutVersion = new EntryJoin(CONNECTION_ID, PLAYER_ID, PLAYER_NAME, EntryJoin.Layer.PROXY, 60_000L, "lobby", null,
			"java", null, OptionalInt.empty(), null);

		assertTrue(new EntryReporter().report(known, false, withVersion));
		assertTrue(new EntryReporter().report(unknown, false, withoutVersion));

		assertEquals(767, known.points.get(0).properties().get("version"));
		assertEquals("vanilla", known.points.get(0).properties().get("client_brand"));
		assertFalse(unknown.points.get(0).properties().containsKey("version"));
		assertFalse(unknown.points.get(0).properties().containsKey("client_brand"));
	}

	@ParameterizedTest
	@CsvSource({"java,java", "bedrock,bedrock", "console,"})
	void entryCarriesOnlyAKnownPlatform(String platform, String expectedPlatform) {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		EntryJoin entry = new EntryJoin(CONNECTION_ID, PLAYER_ID, PLAYER_NAME, EntryJoin.Layer.DIRECT, 60_000L, null, null, platform, null,
			OptionalInt.empty(), null);

		assertTrue(new EntryReporter().report(destination, false, entry));

		assertEquals(expectedPlatform, destination.points.get(0).properties().get("platform"));
	}
}
