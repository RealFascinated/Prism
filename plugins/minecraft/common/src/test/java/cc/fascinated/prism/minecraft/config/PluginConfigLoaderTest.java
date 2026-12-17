package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.client.ServerIdentity;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.support.MemoryConfigFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class PluginConfigLoaderTest {

	private static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	private static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";
	private static final Pattern ID_LINE = Pattern.compile("\\s*id: \"([^\"]*)\"");

	@Test
	void testUnconfiguredFirstStartWritesIdAndKeepsPackagedComments() throws Exception {
		String packagedText = readPackaged("paper");
		MemoryConfigFile configFile = new MemoryConfigFile(null, packagedText);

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
	void testPackagedVelocityDefaultsGenerateId() throws Exception {
		MemoryConfigFile configFile = new MemoryConfigFile(null, readPackaged("velocity"), Set.of(
			PluginSessions.REJOIN_GRACE_PATH,
			PluginCollectors.ONLINE_PATH + ".enabled",
			PluginCollectors.ONLINE_PATH + ".interval"
		));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertEquals(1, configFile.writeCount());
		Assertions.assertNotNull(idValue(configFile.currentText()));
		assertPackagedSetup(load, configFile.currentText());
	}

	@Test
	void testValidFirstStartLoadsWithGeneratedIdentity() {
		MemoryConfigFile configFile = new MemoryConfigFile(null, configTextWithoutId("Survival"));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNotNull(load.config());
		Assertions.assertTrue(load.faults().isEmpty());
		Assertions.assertEquals(7, load.config().identity().id().version());
		Assertions.assertEquals(load.config().identity().id().toString(), idValue(configFile.currentText()));
		Assertions.assertTrue(load.config().geoEnabled());
	}

	@Test
	void testIdIsInsertedBeforeTheSectionSeparator() {
		String text = configTextWithoutId("Survival").replace("\nserver:", "\n\nserver:").replace("\ngeo:", "\n\ngeo:");
		MemoryConfigFile configFile = new MemoryConfigFile(text, text);

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNotNull(load.config());
		String idLine = "  id: \"" + load.config().identity().id() + "\"";
		Assertions.assertEquals(text.replace(ID_COMMENT, ID_COMMENT + "\n" + idLine), configFile.currentText());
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

	@Test
	void testPresentIdIsKeptWithoutWriting() {
		MemoryConfigFile configFile = new MemoryConfigFile(configText("Survival", SERVER_ID), configText("Survival", SERVER_ID));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNotNull(load.config());
		Assertions.assertEquals(SERVER_ID, load.config().identity().id().toString());
		Assertions.assertEquals(0, configFile.writeCount());
	}

	@ParameterizedTest
	@ValueSource(strings = {"not-a-uuid", "", "3f1c2b4a-1234-4abc-8def-0123456789ab", "0190F2A4-7C1E-7D2A-8B3C-4D5E6F708192"})
	void testMalformedPresentIdIsRejectedWithoutWriting(String presentId) {
		MemoryConfigFile configFile = new MemoryConfigFile(configText("Survival", presentId), configText("Survival", SERVER_ID));

		PluginConfigLoad load = PluginConfigLoader.load(configFile);

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> fault.kind() == PluginFault.Kind.INVALID_SERVER_ID && "server.id".equals(fault.setting())));
		Assertions.assertEquals(0, configFile.writeCount());
	}

	@ParameterizedTest
	@ValueSource(strings = {"ftp://analytics.example.com/api", "https://user@analytics.example.com/api", "https://analytics.example.com/api?x=1", "https://analytics.example.com/api#top", "/api", "https://"})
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
	void testGeoDefaultsOnWhenLineIsAbsent() {
		String text = configText("Survival", SERVER_ID).replace("geo:\n  enabled: true\n", "");

		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text));

		Assertions.assertNotNull(load.config());
		Assertions.assertTrue(load.config().geoEnabled());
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

	private static String idValue(String text) {
		for (String line : text.split("\n")) {
			Matcher matcher = ID_LINE.matcher(line);
			if (matcher.matches()) {
				return matcher.group(1);
			}
		}
		return null;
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
