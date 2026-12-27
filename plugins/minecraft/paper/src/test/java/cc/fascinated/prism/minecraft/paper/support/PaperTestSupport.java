package cc.fascinated.prism.minecraft.paper.support;

import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.lifecycle.IdleActivitySource;
import cc.fascinated.prism.minecraft.config.ConfigStore;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Fakes and fixtures shared by the Paper tests. None of them touch Bukkit, so the tests run without a server. */
public final class PaperTestSupport {

	public static final String PROXY_SERVER_ID = "0195f0a4-0000-7000-8000-0000000000aa";

	public static final String API_KEY = "secret-key";

	private static final String CONFIG_TEMPLATE = """
		prism:
		  url: "https://analytics.example.com/api"
		  api-key: "%s"
		server:
		  name: "Survival"
		  id: "0195f0a4-0000-7000-8000-000000000001"
		geo:
		  enabled: %s
		""";

	private PaperTestSupport() {
	}

	public static String configText(boolean geoEnabled) {
		return CONFIG_TEMPLATE.formatted(API_KEY, geoEnabled);
	}

	/**
	 * Creates a runtime whose destination is a fake connection that accepts every registration.
	 *
	 * @param scheduler the fake scheduler
	 * @param log the fake console
	 * @param configStore the config file the runtime loads
	 * @return a runtime that has not been enabled
	 */
	public static PluginRuntime<PaperConfig> runtime(FakeScheduler scheduler, PluginHarness.RecordingLog log, ConfigStore configStore) {
		return runtime(scheduler, log, configStore, (config) -> new PluginHarness.FakeDestination(
			config, ConnectionState.OK, PluginHarness.FakeDestination::accepted));
	}

	public static PluginRuntime<PaperConfig> runtime(
		FakeScheduler scheduler, PluginHarness.RecordingLog log, ConfigStore configStore, Function<PaperConfig, PrismDestination> destinationFactory
	) {
		return new PluginRuntime<>(new PluginPlatform<>(
			PaperConfig.class,
			configStore,
			scheduler,
			destinationFactory,
			(destination, config) -> {
				IdleActivitySource activitySource = new IdleActivitySource(config.sessions().afkTimeout);
				((PluginHarness.FakeDestination) destination.get()).activitySource = activitySource;
				return new BackendLifecycle(destination, activitySource, config.sessions().rejoinGrace, (actor) -> Map.of());
			},
			log,
			Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC),
			() -> PluginActivity.NONE,
			"Paper",
			"1.21.11",
			"0.1.0",
			"prism"
		));
	}

	/**
	 * Encodes a {@code prism:link} body the way the proxy sends it.
	 *
	 * @param proxyServerId the proxy's server ID
	 * @param backendName the backend name the proxy routes this server under
	 * @param apiKey the key the proxy signs with
	 * @return the message body
	 * @throws IOException never, the buffer is in memory
	 */
	public static byte[] linkMessage(String proxyServerId, String backendName, String apiKey) throws IOException {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeUTF(proxyServerId);
			output.writeUTF(backendName);
			output.writeUTF(ProxyLinkMessage.signed(UUID.fromString(proxyServerId), backendName, apiKey).signature());
		}
		return bytes.toByteArray();
	}

	/** A scheduler that records repeating tasks and runs them only when a test fires them. */
	public static final class FakeScheduler implements PluginScheduler {

		public final List<Task> repeating = new ArrayList<>();
		public int asyncRuns;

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
		public void fire(int index) {
			Task recorded = repeating.get(index);
			if (!recorded.cancelled) {
				recorded.task.run();
			}
		}

		/** One recorded repeating task. */
		public static final class Task {

			public final Duration interval;
			final Runnable task;
			public boolean cancelled;

			Task(Duration interval, Runnable task) {
				this.interval = interval;
				this.task = task;
			}
		}
	}
}
