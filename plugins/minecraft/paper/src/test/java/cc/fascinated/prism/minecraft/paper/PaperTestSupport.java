package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.PluginActivity;
import cc.fascinated.prism.minecraft.PluginConfigFile;
import cc.fascinated.prism.minecraft.PluginLog;
import cc.fascinated.prism.minecraft.PluginPlatform;
import cc.fascinated.prism.minecraft.PluginRuntime;
import cc.fascinated.prism.minecraft.PluginScheduler;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Fakes and fixtures shared by the Paper tests. None of them touch Bukkit, so the tests run without a server. */
final class PaperTestSupport {

	static final String PROXY_SERVER_ID = "0195f0a4-0000-7000-8000-0000000000aa";

	private static final String CONFIG_TEMPLATE = """
		prism:
		  url: "https://analytics.example.com/api"
		  api-key: "secret-key"
		server:
		  name: "Survival"
		  id: "0195f0a4-0000-7000-8000-000000000001"
		geo:
		  enabled: %s
		entry-reporting: "%s"
		""";

	private PaperTestSupport() {
	}

	/**
	 * Builds a valid config.yml with the given entry-reporting mode and geography switch.
	 *
	 * @param entryReporting the mode written to the file: auto, on or off
	 * @param geoEnabled the value written to geo.enabled
	 * @return the config text
	 */
	static String configText(String entryReporting, boolean geoEnabled) {
		return CONFIG_TEMPLATE.formatted(geoEnabled, entryReporting);
	}

	/**
	 * Creates a runtime whose platform pieces are all fakes.
	 *
	 * @param scheduler the fake scheduler
	 * @param log the fake console
	 * @param configFile the fake config file
	 * @return a runtime that has not been enabled
	 */
	static PluginRuntime runtime(FakeScheduler scheduler, RecordingLog log, MemoryConfigFile configFile) {
		return new PluginRuntime(new PluginPlatform(
			configFile,
			scheduler,
			(config) -> {
				throw new IllegalStateException("No destination is opened in these tests.");
			},
			log,
			Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC),
			() -> PluginActivity.NONE,
			"Paper",
			"1.21.11",
			"0.1.0"
		));
	}

	/**
	 * Encodes a {@code prism:link} body the way the proxy sends it.
	 *
	 * @param proxyServerId the proxy's server ID
	 * @param backendName the backend name the proxy routes this server under
	 * @return the message body
	 * @throws IOException never, the buffer is in memory
	 */
	static byte[] linkMessage(String proxyServerId, String backendName) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeUTF(proxyServerId);
			output.writeUTF(backendName);
		}
		return bytes.toByteArray();
	}

	/** A scheduler that records repeating tasks and runs them only when a test fires them. */
	static final class FakeScheduler implements PluginScheduler {

		final List<Task> repeating = new ArrayList<>();
		int asyncRuns;

		@Override
		public Runnable scheduleRepeating(Duration interval, Runnable task) {
			Task recorded = new Task(interval, task);
			repeating.add(recorded);
			return () -> recorded.cancelled = true;
		}

		@Override
		public void runAsync(Runnable task) {
			asyncRuns++;
			task.run();
		}

		/**
		 * Runs one recorded task, as the server would when its interval passes. Cancelled tasks do not run.
		 *
		 * @param index the position in scheduling order
		 */
		void fire(int index) {
			Task recorded = repeating.get(index);
			if (!recorded.cancelled) {
				recorded.task.run();
			}
		}

		/** One recorded repeating task. */
		static final class Task {

			final Duration interval;
			final Runnable task;
			boolean cancelled;

			Task(Duration interval, Runnable task) {
				this.interval = interval;
				this.task = task;
			}
		}
	}

	/** An in-memory config.yml. */
	static final class MemoryConfigFile implements PluginConfigFile {

		private String text;

		MemoryConfigFile(String text) {
			this.text = text;
		}

		@Override
		public String readText() {
			return text;
		}

		@Override
		public void writeText(String newText) {
			this.text = newText;
		}

		@Override
		public String defaultText() {
			return text;
		}
	}

	/** A console that keeps every line it was given. */
	static final class RecordingLog implements PluginLog {

		final List<String> warnings = new ArrayList<>();

		@Override
		public void info(String message) {
		}

		@Override
		public void warn(String message) {
			warnings.add(message);
		}
	}
}
