package cc.fascinated.prism.minecraft.paper.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.minecraft.config.PluginConfig;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.Decision;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.FlagState;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.Forwarding;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.ForwardingFlags;
import cc.fascinated.prism.minecraft.paper.support.PaperTestSupport;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EntryOwnershipTest {

	private static final PluginConfig.EntryReporting AUTO = PluginConfig.EntryReporting.AUTO;
	private static final PluginConfig.EntryReporting ON = PluginConfig.EntryReporting.ON;
	private static final PluginConfig.EntryReporting OFF = PluginConfig.EntryReporting.OFF;

	@TempDir
	Path serverRoot;

	@Test
	void modernVelocityForwardingStopsAutoEntriesAndTrustsLinks() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.ENABLED, FlagState.DISABLED), AUTO, true);

		assertFalse(decision.reportsDirectEntries());
		assertFalse(decision.countryInput());
		assertEquals(Forwarding.VELOCITY_MODERN, decision.forwarding());
		assertTrue(decision.trustsLinks());
		assertNull(decision.guidance());
	}

	@Test
	void legacyBungeecordForwardingStopsAutoEntriesButNeverTrustsLinks() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.DISABLED, FlagState.ENABLED), AUTO, true);

		assertFalse(decision.reportsDirectEntries());
		assertEquals(Forwarding.BUNGEECORD_LEGACY, decision.forwarding());
		assertFalse(decision.trustsLinks());
	}

	@Test
	void directServerAutoReportsEntriesWithCountryInput() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.DISABLED, FlagState.DISABLED), AUTO, true);

		assertTrue(decision.reportsDirectEntries());
		assertTrue(decision.countryInput());
		assertEquals(Forwarding.NONE, decision.forwarding());
	}

	@Test
	void disabledGeographyKeepsEntriesWithoutCountryInput() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.DISABLED, FlagState.DISABLED), AUTO, false);

		assertTrue(decision.reportsDirectEntries());
		assertFalse(decision.countryInput());
	}

	@Test
	void unreadableFlagLeavesAutoUnresolvedWithGuidance() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.UNKNOWN, FlagState.DISABLED), AUTO, true);

		assertFalse(decision.reportsDirectEntries());
		assertEquals(Forwarding.NONE, decision.forwarding());
		assertSetupGuidance(decision.guidance(), "entry-reporting");
	}

	@Test
	void onAcceptsAnUnreadableFlagAsDirect() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.UNKNOWN, FlagState.UNKNOWN), ON, true);

		assertTrue(decision.reportsDirectEntries());
		assertTrue(decision.countryInput());
		assertNull(decision.guidance());
	}

	@Test
	void onRejectsKnownForwardingWithGuidance() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.ENABLED, FlagState.DISABLED), ON, true);

		assertFalse(decision.reportsDirectEntries());
		assertEquals(Forwarding.VELOCITY_MODERN, decision.forwarding());
		assertSetupGuidance(decision.guidance(), "entry-reporting");
	}

	@Test
	void offDisablesEntriesEvenWhenForwardingIsDetected() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.ENABLED, FlagState.DISABLED), OFF, true);

		assertFalse(decision.reportsDirectEntries());
		assertFalse(decision.countryInput());
		assertEquals(Forwarding.VELOCITY_MODERN, decision.forwarding());
		assertNull(decision.guidance());
	}

	@Test
	void offDisablesEntriesOnDirectServerWithoutGuidance() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.DISABLED, FlagState.DISABLED), OFF, true);

		assertFalse(decision.reportsDirectEntries());
		assertNull(decision.guidance());
	}

	@Test
	void readsBothForwardingFlagsFromPaperSettings() throws IOException {
		writeFile(serverRoot.resolve("config").resolve("paper-global.yml"), "proxies:\n  velocity:\n    enabled: true\n");
		writeFile(serverRoot.resolve("spigot.yml"), "settings:\n  bungeecord: false\n");

		ForwardingFlags flags = EntryOwnership.readFlags(serverRoot);

		assertEquals(new ForwardingFlags(FlagState.ENABLED, FlagState.DISABLED), flags);
	}

	@Test
	void missingBrokenOrNonBooleanSettingsReadAsUnknown() throws IOException {
		writeFile(serverRoot.resolve("config").resolve("paper-global.yml"), "proxies:\n  velocity:\n    enabled: \"yes\"\n");
		writeFile(serverRoot.resolve("spigot.yml"), "settings: [ broken\n");

		assertEquals(new ForwardingFlags(FlagState.UNKNOWN, FlagState.UNKNOWN), EntryOwnership.readFlags(serverRoot));
	}

	@Test
	void absentSettingsFilesReadAsUnknown() {
		assertEquals(new ForwardingFlags(FlagState.UNKNOWN, FlagState.UNKNOWN), EntryOwnership.readFlags(serverRoot));
	}

	@Test
	void oversizedSettingsFileIsNotParsed() throws IOException {
		String padding = " ".repeat((int) EntryOwnership.MAX_SETTINGS_BYTES);
		writeFile(serverRoot.resolve("spigot.yml"), "settings:\n  bungeecord: true\n" + padding);

		assertEquals(FlagState.UNKNOWN, EntryOwnership.readFlags(serverRoot).bungeecord());
	}

	@Test
	void resolveReadsTheConfigAndShowsGuidanceWhenAutoCannotDecide() {
		PaperTestSupport.FakeScheduler scheduler = new PaperTestSupport.FakeScheduler();
		PaperTestSupport.MemoryConfigFile configFile = new PaperTestSupport.MemoryConfigFile(PaperTestSupport.configText("auto", true));
		PluginRuntime runtime = PaperTestSupport.runtime(scheduler, new PaperTestSupport.RecordingLog(), configFile);
		EntryOwnership ownership = new EntryOwnership(runtime, configFile, scheduler, serverRoot);

		ownership.refresh();

		assertFalse(ownership.decision().reportsDirectEntries());
		assertNotNull(ownership.decision().guidance());
		assertEquals(1, runtime.status().faults().size());
	}

	@Test
	void resolveDisablesEntriesWhenTheConfigIsUnusable() {
		PaperTestSupport.FakeScheduler scheduler = new PaperTestSupport.FakeScheduler();
		PaperTestSupport.MemoryConfigFile configFile = new PaperTestSupport.MemoryConfigFile("prism:\n  url: \"https://analytics.example.com/api\"\n");
		PluginRuntime runtime = PaperTestSupport.runtime(scheduler, new PaperTestSupport.RecordingLog(), configFile);
		EntryOwnership ownership = new EntryOwnership(runtime, configFile, scheduler, serverRoot);

		ownership.refresh();

		assertEquals(Decision.DISABLED, ownership.decision());
	}

	private static void assertSetupGuidance(PluginFault guidance, String setting) {
		assertNotNull(guidance);
		assertEquals(PluginFault.Kind.SETUP, guidance.kind());
		assertEquals(setting, guidance.setting());
	}

	private static void writeFile(Path file, String text) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

}
