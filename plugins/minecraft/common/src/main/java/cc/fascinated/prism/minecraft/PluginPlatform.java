package cc.fascinated.prism.minecraft;

import java.util.function.Function;

/**
 * The platform pieces a runtime needs. Each adapter builds one at startup and hands it to {@link PluginRuntime}.
 *
 * @param configFile the platform's config.yml
 * @param scheduler the platform's timer
 * @param destinationFactory opens a Prism connection for a validated configuration
 * @param log the server console
 * @param software the server software name, at most 32 characters
 * @param gameVersion the game version, at most 32 characters, or null when unknown
 * @param pluginVersion the version of this plugin, at most 64 characters
 */
public record PluginPlatform(
	PluginConfigFile configFile,
	PluginScheduler scheduler,
	Function<PluginConfig, PrismDestination> destinationFactory,
	PluginLog log,
	String software,
	String gameVersion,
	String pluginVersion
) {
}
