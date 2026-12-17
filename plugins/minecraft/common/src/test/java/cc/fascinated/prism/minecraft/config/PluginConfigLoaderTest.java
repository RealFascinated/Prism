package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.support.MemoryConfigFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

final class PluginConfigLoaderTest {

	private static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	private static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";
	private static final Pattern ID_LINE = Pattern.compile("\\s*id: \"([^\"]*)\"");

	static Stream<Arguments> packagedPlatforms() {
		Set<String> paperPaths = Stream.concat(PluginSessions.PATHS.stream(), PluginCollectors.PATHS.stream()).collect(Collectors.toUnmodifiableSet());
		Set<String> velocityPaths = Set.of(PluginSessions.REJOIN_GRACE_PATH, PluginCollectors.ONLINE_PATH + ".enabled", PluginCollectors.ONLINE_PATH + ".interval");
		return Stream.of(Arguments.of("paper", paperPaths), Arguments.of("velocity", velocityPaths));
	}

	@ParameterizedTest
	@MethodSource("packagedPlatforms")
	void testUnconfiguredFirstStartWritesIdAndKeepsPackagedComments(String platform, Set<String> platformPaths) throws Exception {
		String packagedText = readPackaged(platform);
		MemoryConfigFile configFile = new MemoryConfigFile(null, packagedText, platformPaths);

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertEquals(1, configFile.writeCount());
		assertPackagedSetup(load, configFile.currentText());

		List<String> writtenLines = List.of(configFile.currentText().split("\n"));
		List<String> packagedLines = List.of(packagedText.split("\n"));
		Assertions.assertEquals(packagedLines.size() + 1, writtenLines.size());
		Assertions.assertEquals(packagedLines, withoutIdLine(writtenLines));
		int commentIndex = writtenLines.indexOf("  " + ID_COMMENT);
		Assertions.assertTrue(ID_LINE.matcher(writtenLines.get(commentIndex + 1)).matches());
	}

	@Test
	void testRemovedIdLineIsRegeneratedUnderItsComment() {
		String text = configText("Survival", SERVER_ID).replace("\ngeo:", "\n\ngeo:");
		MemoryConfigFile configFile = new MemoryConfigFile(text, text);
		Assertions.assertEquals(SERVER_ID, PluginConfigLoader.load(configFile).config().identity().id().toString());
		configFile.replaceText(text.replace("  id: \"" + SERVER_ID + "\"\n", ""));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNotNull(load.config());
		Assertions.assertEquals(1, configFile.writeCount());
		Assertions.assertEquals(7, load.config().identity().id().version());
		String newId = load.config().identity().id().toString();
		Assertions.assertNotEquals(SERVER_ID, newId);
		Assertions.assertEquals(text.replace(SERVER_ID, newId), configFile.currentText());
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "3f1c2b4a-1234-4abc-8def-0123456789ab", "0190F2A4-7C1E-7D2A-8B3C-4D5E6F708192"})
	void testMalformedPresentIdIsRejectedWithoutWriting(String presentId) {
		MemoryConfigFile configFile = new MemoryConfigFile(configText("Survival", presentId), configText("Survival", SERVER_ID));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.INVALID_SERVER_ID && "server.id".equals(fault.setting())));
		Assertions.assertEquals(0, configFile.writeCount());
	}

	@ParameterizedTest
	@ValueSource(strings = {"ftp://analytics.example.com/api", "https://user@analytics.example.com/api", "https://analytics.example.com/api?x=1", "/api"})
	void testMalformedUrlIsRejected(String url) {
		String text = configText("Survival", SERVER_ID).replace("https://analytics.example.com/api", url);
		MemoryConfigFile configFile = new MemoryConfigFile(text, text);

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.INVALID_SETTING && "prism.url".equals(fault.setting())));
	}

	@Test
	void testTrailingSlashIsStrippedFromUrl() {
		String text = configText("Survival", SERVER_ID).replace("https://analytics.example.com/api", "https://analytics.example.com/api/");

		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text));

		Assertions.assertEquals("https://analytics.example.com/api", load.config().prismUrl());
	}

	@Test
	void testUnknownOptionIsRejected() {
		String text = configText("Survival", SERVER_ID).replace("  url:", "  retries: 3\n  url:");

		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text));

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.INVALID_SETTING && "prism.retries".equals(fault.setting())));
	}

	@Test
	void testServerNameLengthLimit() {
		String maximumName = "a".repeat(64);
		String tooLongName = "a".repeat(65);

		PluginConfigLoad accepted = PluginConfigLoader.load(new MemoryConfigFile(configText(maximumName, SERVER_ID), configText(maximumName, SERVER_ID)));
		PluginConfigLoad rejected = PluginConfigLoader.load(new MemoryConfigFile(configText(tooLongName, SERVER_ID), configText(tooLongName, SERVER_ID)));

		Assertions.assertNotNull(accepted.config());
		Assertions.assertNull(rejected.config());
		Assertions.assertTrue(rejected.faults().stream().anyMatch((fault) -> "server.name".equals(fault.setting())));
	}

	@Test
	void testFailedWriteKeepsDeliveryOff() {
		MemoryConfigFile configFile = new MemoryConfigFile(null, configTextWithoutId("Survival"));
		configFile.failWrites();

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.PERSISTENCE_FAILED));
	}

	@Test
	void testToStringHidesApiKey() {
		String text = configText("Survival", SERVER_ID);

		PluginConfig config = PluginConfigLoader.load(new MemoryConfigFile(text, text)).config();

		Assertions.assertFalse(config.toString().contains("secret-key-value"));
	}

	private static void assertPackagedSetup(PluginConfigLoad load, String text) {
		Assertions.assertEquals("https://prism.fascinated.cc/api", PluginConfigDocument.parse(text).value("prism.url"));
		Assertions.assertEquals(List.of("prism.api-key", "server.name"), load.faults().stream().map(PluginFault::setting).toList());
		Assertions.assertTrue(load.faults().stream().allMatch((fault) -> fault.kind() == PluginFault.Kind.MISSING_SETTING));
	}

	private static String readPackaged(String platform) throws Exception {
		return Files.readString(Path.of("..", platform, "src", "main", "resources", "config.yml"));
	}

	private static List<String> withoutIdLine(List<String> lines) {
		List<String> kept = new ArrayList<>();
		for (String line : lines) {
			if (!ID_LINE.matcher(line).matches()) {
				kept.add(line);
			}
		}
		return kept;
	}

	private static String configTextWithoutId(String serverName) {
		return """
			prism:
			  url: "https://analytics.example.com/api"
			  api-key: "secret-key-value"
			server:
			  name: "%s"
			  %s
			geo:
			  enabled: true
			""".formatted(serverName, ID_COMMENT);
	}

	private static String configText(String serverName, String serverId) {
		return """
			prism:
			  url: "https://analytics.example.com/api"
			  api-key: "secret-key-value"
			server:
			  name: "%s"
			  %s
			  id: "%s"
			geo:
			  enabled: true
			""".formatted(serverName, ID_COMMENT, serverId);
	}
}
