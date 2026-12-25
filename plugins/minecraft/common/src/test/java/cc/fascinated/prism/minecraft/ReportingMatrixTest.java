package cc.fascinated.prism.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.EntryReporter;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReportingMatrixTest {

	private static final UUID CONNECTION_ID = UUID.fromString("0190f2a4-0000-7d2a-8b3c-4d5e6f708001");
	private static final UUID PLAYER_ID = UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab");
	private static final String PLAYER_NAME = "Prefix_PlayerOne";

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
	@CsvSource({"java,java", "bedrock,bedrock"})
	void entryCarriesOnlyAKnownPlatform(String platform, String expectedPlatform) {
		PluginHarness.FakeDestination destination = new PluginHarness.FakeDestination(null, null, null);
		EntryJoin entry = new EntryJoin(CONNECTION_ID, PLAYER_ID, PLAYER_NAME, EntryJoin.Layer.DIRECT, 60_000L, null, null, platform, null,
			OptionalInt.empty(), null);

		assertTrue(new EntryReporter().report(destination, false, entry));

		assertEquals(expectedPlatform, destination.points.get(0).properties().get("platform"));
	}
}
