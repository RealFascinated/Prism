package cc.fascinated.prism.minecraft.platform;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.minecraft.config.PluginConfig;
import cc.fascinated.prism.minecraft.config.PluginConfigFile;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import java.time.Clock;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The platform pieces a runtime needs. Each adapter builds one at startup and hands it to {@link PluginRuntime}.
 *
 * @param configFile the platform's config.yml
 * @param scheduler the platform's timers and background threads
 * @param destinationFactory opens a Prism connection for a validated configuration
 * @param log the server console
 * @param clock the time source for console repeat intervals
 * @param activity reads the live figures the adapter tracks, called when the status is shown
 * @param software the server software name, at most 32 characters
 * @param gameVersion the game version, at most 32 characters, or null when unknown
 * @param pluginVersion the version of this plugin, at most 64 characters
 * @param commandName the admin command's root word without the slash, such as {@code prism}, as players type it
 */
public record PluginPlatform(
	PluginConfigFile configFile,
	PluginScheduler scheduler,
	Function<PluginConfig, PrismDestination> destinationFactory,
	PluginLog log,
	Clock clock,
	Supplier<PluginActivity> activity,
	String software,
	String gameVersion,
	String pluginVersion,
	String commandName
) {
}
