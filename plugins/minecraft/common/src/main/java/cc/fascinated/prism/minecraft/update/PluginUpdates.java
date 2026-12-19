package cc.fascinated.prism.minecraft.update;

import cc.fascinated.prism.minecraft.config.ConfigRoot;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Wires and starts the update checks for one platform, so every platform checks the same way: the same backend update
 * endpoint, the same staging folder under the data folder and the same schedule from the {@code updates} config.
 */
public final class PluginUpdates {

	private static final String STAGING_DIRECTORY = "updates";

	/**
	 * Starts the update service when the config enables updates. A null config means the last start had an invalid config,
	 * so no update is checked until a valid start.
	 *
	 * @param config the validated settings, or null when the config is invalid
	 * @param scheduler the platform's timers and background threads
	 * @param log the server console
	 * @param dataFolder the plugin's data folder, which holds the staging directory
	 * @param installer places a verified jar for the next start
	 * @param platform the platform key in the release, such as {@code paper}
	 * @param pluginVersion the version this plugin is running
	 * @param readyListener receives the version each time a new jar is installed
	 * @return the started service to stop when the plugin disables, or empty when updates are off
	 */
	public static Optional<UpdateService> start(ConfigRoot config, PluginScheduler scheduler, PluginLog log, Path dataFolder,
		UpdateInstaller installer, String platform, String pluginVersion, Consumer<String> readyListener) {
		if (config == null || !config.updates().enabled) {
			return Optional.empty();
		}
		Path stagingDirectory = dataFolder.resolve(STAGING_DIRECTORY);
		UpdateChecker checker = new UpdateChecker(new HttpUpdateFetcher(), SignatureVerifier.fromPackagedKey(),
			UpdateUrls.backendUpdateUri(config.prism().url), stagingDirectory);
		UpdateService service = new UpdateService(scheduler, checker, installer, log, Clock.systemUTC(), stagingDirectory,
			platform, pluginVersion, readyListener);
		service.start(config.updates().checkInterval);
		return Optional.of(service);
	}
}
