package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.support.MemoryConfigStore;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

final class ConfigEngineTest {

	private static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	private static final String NAME_COMMENT = "  # Choose a name to show in Prism. You can rename this server at any time.";

	static Stream<Arguments> invalidValues() {
		return Stream.of(
			Arguments.of("    max-types: 64", "    max-types: 0", "collectors.mobs.max-types", PluginFault.Kind.INVALID_SETTING),
			Arguments.of("  afk-timeout: 1m", "  afk-timeout: 5s", "sessions.afk-timeout", PluginFault.Kind.INVALID_SETTING),
			Arguments.of("  api-key: \"secret-key-value\"", "  api-key: \"\"", "prism.api-key", PluginFault.Kind.MISSING_SETTING),
			Arguments.of("https://analytics.example.com/api", "ftp://analytics.example.com/api", "prism.url", PluginFault.Kind.INVALID_SETTING),
			Arguments.of("  name: \"Survival\"", "  name: \"" + "a".repeat(65) + "\"", "server.name", PluginFault.Kind.INVALID_SETTING),
			Arguments.of("  check-interval: 360m", "  check-interval: 5m", "updates.check-interval", PluginFault.Kind.INVALID_SETTING)
		);
	}

	@Test
	void testMissingKeysAreInsertedWithTheirCommentsAndRequiredOnesReported() {
		MemoryConfigStore store = new MemoryConfigStore(null);

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertNull(load.root());
		Assertions.assertEquals(List.of("prism.api-key", "server.name"), load.faults().stream().map(PluginFault::setting).toList());
		Assertions.assertTrue(load.faults().stream().allMatch((fault) -> fault.kind() == PluginFault.Kind.MISSING_SETTING));
		Assertions.assertTrue(store.readText().contains("  # Estimate each player's country on entry. Set to false to turn this off.\n  enabled: true\n"), store::readText);
	}

	@Test
	void testStaleKeysAreRemovedAndLoggedInOneLine() {
		String text = paperConfig("Survival", SERVER_ID)
			.replace("  count-input: false\n", "  count-input: false\n  heartbeat: 30s\n") + "retries: 3\n";
		MemoryConfigStore store = new MemoryConfigStore(text);
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, log);

		Assertions.assertNotNull(load.root());
		Assertions.assertFalse(store.readText().contains("heartbeat"));
		Assertions.assertFalse(store.readText().contains("retries"));
		Assertions.assertEquals(1, log.infos.size());
		Assertions.assertTrue(log.infos.get(0).contains("sessions.heartbeat"));
		Assertions.assertTrue(log.infos.get(0).contains("retries"));
	}

	@Test
	void testUserValuesAreKeptAndCommentsAreRewrittenFromCode() {
		String text = paperConfig("Survival", SERVER_ID).replace("  name: \"Survival\"", "  # my own note\n  name: \"Survival\"");
		MemoryConfigStore store = new MemoryConfigStore(text);

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertEquals("Survival", load.root().server.name);
		Assertions.assertEquals(SERVER_ID, load.root().server.id);
		Assertions.assertFalse(store.readText().contains("my own note"));
		Assertions.assertTrue(store.readText().contains(NAME_COMMENT + "\n  name: "), store::readText);
	}

	@Test
	void testTopLevelSectionsAreSeparatedByOneBlankLine() {
		MemoryConfigStore store = new MemoryConfigStore(paperConfig("Survival", SERVER_ID));

		PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		List<String> lines = store.readText().lines().toList();
		boolean firstKey = true;
		for (int index = 0; index < lines.size(); index++) {
			if (!isTopLevelKey(lines.get(index))) {
				continue;
			}
			if (!firstKey) {
				int blockStart = index;
				while (lines.get(blockStart - 1).startsWith("#")) {
					blockStart--;
				}
				Assertions.assertEquals("", lines.get(blockStart - 1), "No blank line before " + lines.get(index));
			}
			firstKey = false;
		}
		Assertions.assertFalse(store.readText().contains("\n\n\n"));
	}

	@Test
	void testKeysAreWrittenInFieldDeclarationOrder() {
		MemoryConfigStore store = new MemoryConfigStore(null);

		PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		List<String> keys = store.readText().lines()
			.filter((line) -> line.matches("\\s*[a-z][a-z-]*:.*"))
			.map((line) -> line.strip().substring(0, line.strip().indexOf(':')))
			.toList();
		Assertions.assertEquals(List.of(
			"prism", "url", "api-key",
			"server", "name", "id",
			"geo", "enabled",
			"sessions", "rejoin-grace", "afk-timeout", "count-input",
			"collectors",
			"online", "enabled", "interval",
			"ticks", "enabled", "interval",
			"memory", "enabled", "interval",
			"gc", "enabled", "interval",
			"worlds", "enabled", "interval",
			"mobs", "enabled", "interval", "max-types",
			"world-size", "enabled", "interval",
			"updates", "enabled", "check-interval"
		), keys);
	}

	@Test
	void testPaperAndVelocityWriteTheirOwnShapes() {
		MemoryConfigStore paperStore = new MemoryConfigStore(null);
		MemoryConfigStore velocityStore = new MemoryConfigStore(null);

		PluginConfigEngine.load(PaperConfig.class, paperStore, new PluginHarness.RecordingLog());
		PluginConfigEngine.load(ProxyConfig.class, velocityStore, new PluginHarness.RecordingLog());

		Assertions.assertTrue(paperStore.readText().contains("max-types: 64"));
		Assertions.assertFalse(velocityStore.readText().contains("mobs:"));
		Assertions.assertFalse(velocityStore.readText().contains("afk-timeout"));
		Assertions.assertTrue(velocityStore.readText().contains("online:"));
	}

	@ParameterizedTest
	@MethodSource("invalidValues")
	void testEachValidationRuleBlocksTheConfig(String original, String replacement, String setting, PluginFault.Kind kind) {
		String text = paperConfig("Survival", SERVER_ID).replace(original, replacement);

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, new MemoryConfigStore(text), new PluginHarness.RecordingLog());

		Assertions.assertNull(load.root());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == kind && setting.equals(fault.setting())));
	}

	@Test
	void testAbsentServerIdIsGeneratedAsUuidV7AndSaved() {
		String text = paperConfig("Survival", SERVER_ID).replace("  id: \"" + SERVER_ID + "\"\n", "");
		MemoryConfigStore store = new MemoryConfigStore(text);

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertNotNull(load.root());
		UUID generated = UUID.fromString(load.root().server.id);
		Assertions.assertEquals(7, generated.version());
		Assertions.assertTrue(store.readText().contains(generated.toString()));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "3f1c2b4a-1234-4abc-8def-0123456789ab", "0190F2A4-7C1E-7D2A-8B3C-4D5E6F708192"})
	void testMalformedServerIdIsReported(String presentId) {
		MemoryConfigStore store = new MemoryConfigStore(paperConfig("Survival", presentId));

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertNull(load.root());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.INVALID_SERVER_ID && "server.id".equals(fault.setting())));
	}

	@Test
	void testSecondSyncOfSyncedTextWritesNothing() {
		MemoryConfigStore store = new MemoryConfigStore(paperConfig("Survival", SERVER_ID));
		PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());
		int writesAfterFirstLoad = store.writeCount();

		PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertEquals(1, writesAfterFirstLoad);
		Assertions.assertEquals(writesAfterFirstLoad, store.writeCount());
	}

	@Test
	void testFailedSaveReportsFaultAndKeepsConfigUsable() {
		MemoryConfigStore store = new MemoryConfigStore(paperConfig("Survival", SERVER_ID));
		store.failWrites();

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertNotNull(load.root());
		Assertions.assertEquals("Survival", load.root().server.name);
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.PERSISTENCE_FAILED));
	}

	@Test
	void testSetSettingWritesTheValueAndKeepsCommentsAndOtherValues() {
		MemoryConfigStore store = new MemoryConfigStore(paperConfig("Survival", SERVER_ID));

		List<PluginFault> faults = PluginConfigEngine.setSetting(PaperConfig.class, store, new PluginHarness.RecordingLog(),
			"prism_sk_Q7x9Lm2Vb4Kp8Rt1", "prism", "api-key");

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());
		Assertions.assertTrue(faults.isEmpty());
		Assertions.assertEquals("prism_sk_Q7x9Lm2Vb4Kp8Rt1", load.root().prism.apiKey);
		Assertions.assertEquals("Survival", load.root().server.name);
		Assertions.assertTrue(store.readText().contains("  # Enter a secret key for your project. Keep it private.\n  api-key: "), store::readText);
	}

	@Test
	void testMissingUpdatesSectionGetsDefaults() {
		String text = paperConfig("Survival", SERVER_ID).replace("updates:\n  enabled: true\n  check-interval: 360m\n", "");
		MemoryConfigStore store = new MemoryConfigStore(text);

		ConfigLoad<PaperConfig> load = PluginConfigEngine.load(PaperConfig.class, store, new PluginHarness.RecordingLog());

		Assertions.assertTrue(load.root().updates.enabled);
		Assertions.assertEquals(Duration.ofMinutes(360), load.root().updates.checkInterval);
		Assertions.assertTrue(store.readText().contains("  check-interval: 360m\n"), store::readText);
	}

	private static boolean isTopLevelKey(String line) {
		return !line.isEmpty() && !Character.isWhitespace(line.charAt(0)) && line.charAt(0) != '#';
	}

	private static String paperConfig(String name, String serverId) {
		return String.join("\n",
			"prism:",
			"  url: \"https://analytics.example.com/api\"",
			"  api-key: \"secret-key-value\"",
			"server:",
			"  name: \"" + name + "\"",
			"  id: \"" + serverId + "\"",
			"geo:",
			"  enabled: true",
			"sessions:",
			"  afk-timeout: 1m",
			"  count-input: false",
			"  rejoin-grace: 1m",
			"collectors:",
			"  online:",
			"    enabled: true",
			"    interval: 1s",
			"  ticks:",
			"    enabled: true",
			"    interval: 1s",
			"  memory:",
			"    enabled: true",
			"    interval: 1s",
			"  gc:",
			"    enabled: true",
			"    interval: 15s",
			"  worlds:",
			"    enabled: true",
			"    interval: 30s",
			"  mobs:",
			"    enabled: true",
			"    interval: 30s",
			"    max-types: 64",
			"  world-size:",
			"    enabled: true",
			"    interval: 30m",
			"updates:",
			"  enabled: true",
			"  check-interval: 360m",
			"");
	}
}
