package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.support.MemoryConfigFile;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

final class PluginSessionsConfigTest {

	private static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	private static final String BASE_TEXT = """
		prism:
		  url: "https://analytics.example.com/api"
		  api-key: "secret"
		server:
		  name: "Lobby"
		  id: "%s"
		geo:
		  enabled: true
		entry-reporting: "auto"
		""".formatted(SERVER_ID);

	@Test
	void testAbsentSessionsUseTheDefaults() {
		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(BASE_TEXT, BASE_TEXT));

		Assertions.assertEquals(PluginSessions.DEFAULT, load.config().sessions());
		Assertions.assertEquals(Duration.ofMinutes(1), load.config().sessions().afkTimeout());
		Assertions.assertFalse(load.config().sessions().countInput());
		Assertions.assertEquals(Duration.ofMinutes(1), load.config().sessions().rejoinGrace());
		Assertions.assertEquals(Duration.ofSeconds(30), load.config().sessions().heartbeat());
	}

	@Test
	void testExplicitSessionsAreParsed() {
		String text = BASE_TEXT + """
			sessions:
			  afk-timeout: 30m
			  count-input: true
			  rejoin-grace: 0s
			  heartbeat: 10s
			""";

		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text));

		Assertions.assertTrue(load.faults().isEmpty(), load.faults().toString());
		PluginSessions sessions = load.config().sessions();
		Assertions.assertEquals(Duration.ofMinutes(30), sessions.afkTimeout());
		Assertions.assertTrue(sessions.countInput());
		Assertions.assertEquals(Duration.ZERO, sessions.rejoinGrace());
		Assertions.assertEquals(Duration.ofSeconds(10), sessions.heartbeat());
	}

	@ParameterizedTest
	@ValueSource(strings = {"5s", "31m", "1h", "later", "-1m"})
	void testAfkTimeoutOutsideItsRangeIsRejected(String value) {
		assertRejected("sessions.afk-timeout", "afk-timeout: " + value);
	}

	@ParameterizedTest
	@ValueSource(strings = {"6m", "-1m", "90"})
	void testRejoinGraceOutsideItsRangeIsRejected(String value) {
		assertRejected("sessions.rejoin-grace", "rejoin-grace: " + value);
	}

	@ParameterizedTest
	@ValueSource(strings = {"9s", "31s", "1m"})
	void testHeartbeatOutsideItsRangeIsRejected(String value) {
		assertRejected("sessions.heartbeat", "heartbeat: " + value);
	}

	@Test
	void testCountInputMustBeABoolean() {
		assertRejected("sessions.count-input", "count-input: maybe");
	}

	@Test
	void testPlatformWithoutSessionsRejectsTheSettings() {
		String text = BASE_TEXT + """
			sessions:
			  heartbeat: 30s
			""";

		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text, Set.of()));

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> "sessions.heartbeat".equals(fault.setting())
			&& fault.kind() == PluginFault.Kind.INVALID_SETTING));
	}

	private static void assertRejected(String path, String sessionLine) {
		String text = BASE_TEXT + "sessions:\n  " + sessionLine + "\n";
		PluginConfigLoad load = PluginConfigLoader.load(new MemoryConfigFile(text, text));

		Assertions.assertNull(load.config());
		Assertions.assertTrue(load.faults().stream().anyMatch((fault) -> path.equals(fault.setting())
			&& fault.kind() == PluginFault.Kind.INVALID_SETTING), load.faults().toString());
	}
}
