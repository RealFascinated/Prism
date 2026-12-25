package cc.fascinated.prism.minecraft.paper.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.Decision;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.FlagState;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.Forwarding;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership.ForwardingFlags;
import cc.fascinated.prism.minecraft.paper.support.PaperTestSupport;
import cc.fascinated.prism.minecraft.support.MemoryConfigStore;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EntryOwnershipTest {

	@TempDir
	Path serverRoot;

	@ParameterizedTest
	@CsvSource({
		"ENABLED, DISABLED, true, false, false, VELOCITY_MODERN, true",
		"DISABLED, ENABLED, true, false, false, BUNGEECORD_LEGACY, false",
		"DISABLED, DISABLED, true, true, true, NONE, false",
		"DISABLED, DISABLED, false, true, false, NONE, false",
		"ENABLED, ENABLED, true, false, false, VELOCITY_MODERN, true"
	})
	void testForwardingFlagsAndGeographyDecideWhoReportsEntries(FlagState velocityFlag, FlagState bungeecordFlag, boolean geoEnabled, boolean reportsDirectEntries,
		boolean countryInput, Forwarding forwarding, boolean trustsLinks) {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(velocityFlag, bungeecordFlag), geoEnabled);

		assertEquals(reportsDirectEntries, decision.reportsDirectEntries());
		assertEquals(countryInput, decision.countryInput());
		assertEquals(forwarding, decision.forwarding());
		assertEquals(trustsLinks, decision.trustsLinks());
	}

	@Test
	void unreadableFlagLeavesAutoUnresolvedWithGuidance() {
		Decision decision = EntryOwnership.decide(new ForwardingFlags(FlagState.UNKNOWN, FlagState.DISABLED), true);

		assertFalse(decision.reportsDirectEntries());
		assertEquals(Forwarding.NONE, decision.forwarding());
		PluginFault guidance = decision.guidance();
		assertNotNull(guidance);
		assertEquals(PluginFault.Kind.SETUP, guidance.kind());
		assertNull(guidance.setting());
	}

	@Test
	void readsBothForwardingFlagsFromPaperSettings() throws IOException {
		writeFile(serverRoot.resolve("config").resolve("paper-global.yml"), "proxies:\n  velocity:\n    enabled: true\n");
		writeFile(serverRoot.resolve("spigot.yml"), "settings:\n  bungeecord: false\n");

		ForwardingFlags flags = EntryOwnership.readFlags(serverRoot);

		assertEquals(new ForwardingFlags(FlagState.ENABLED, FlagState.DISABLED), flags);
	}

	@Test
	void testMissingBrokenOrNonBooleanSettingsReadAsUnknown() throws IOException {
		assertEquals(new ForwardingFlags(FlagState.UNKNOWN, FlagState.UNKNOWN), EntryOwnership.readFlags(serverRoot));

		writeFile(serverRoot.resolve("config").resolve("paper-global.yml"), "proxies:\n  velocity:\n    enabled: \"yes\"\n");
		writeFile(serverRoot.resolve("spigot.yml"), "settings: [ broken\n");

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
		MemoryConfigStore configStore = new MemoryConfigStore(PaperTestSupport.configText(true));
		PluginRuntime<PaperConfig> runtime = PaperTestSupport.runtime(scheduler, new PluginHarness.RecordingLog(), configStore);
		runtime.reload();
		EntryOwnership ownership = new EntryOwnership(runtime, scheduler, serverRoot);

		ownership.refresh();

		assertFalse(ownership.decision().reportsDirectEntries());
		PluginFault guidance = ownership.decision().guidance();
		assertNotNull(guidance);
		assertEquals(List.of(guidance), runtime.status().faults());
		List<Component> messages = new ArrayList<>();
		runtime.notifyAdminJoin(true, messages::add);
		assertEquals(List.of("Prism » ⚠ " + guidance.detail()),
			messages.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList());
	}

	@Test
	void resolveDisablesEntriesWhenTheConfigIsUnusable() {
		PaperTestSupport.FakeScheduler scheduler = new PaperTestSupport.FakeScheduler();
		MemoryConfigStore configStore = new MemoryConfigStore("prism:\n  url: \"https://analytics.example.com/api\"\n");
		PluginRuntime<PaperConfig> runtime = PaperTestSupport.runtime(scheduler, new PluginHarness.RecordingLog(), configStore);
		runtime.reload();
		EntryOwnership ownership = new EntryOwnership(runtime, scheduler, serverRoot);

		ownership.refresh();

		assertEquals(Decision.DISABLED, ownership.decision());
	}

	private static void writeFile(Path file, String text) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

}
