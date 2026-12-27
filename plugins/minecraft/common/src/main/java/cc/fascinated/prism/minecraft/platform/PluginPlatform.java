package cc.fascinated.prism.minecraft.platform;

import cc.fascinated.prism.minecraft.config.ConfigRoot;
import cc.fascinated.prism.minecraft.config.ConfigStore;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import java.time.Clock;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The platform pieces a runtime needs. Each adapter builds one at startup and hands it to {@link PluginRuntime}.
 *
 * @param rootType the platform's config root class, which declares every key the config file may hold
 * @param configStore where the platform's config file lives
 * @param scheduler the platform's timers and background threads
 * @param destinationFactory opens a Prism connection for a validated configuration
 * @param backendLifecycleFactory builds the per-player lifecycle from a supplier of the current connection, or
 * null on a platform that reports no backend players
 * @param log the server console
 * @param clock the time source for console repeat intervals
 * @param activity reads the live figures the adapter tracks, called when the status is shown
 * @param software the server software name, at most 32 characters
 * @param gameVersion the game version, at most 32 characters, or null when unknown
 * @param pluginVersion the version of this plugin, at most 64 characters
 * @param commandName the admin command's root word without the slash, such as {@code prism}, as players type it
 * @param <T> the platform's config root type
 */
public record PluginPlatform<T extends ConfigRoot>(
	Class<T> rootType,
	ConfigStore configStore,
	PluginScheduler scheduler,
	Function<T, PrismDestination> destinationFactory,
	BiFunction<Supplier<PrismDestination>, T, BackendLifecycle> backendLifecycleFactory,
	PluginLog log,
	Clock clock,
	Supplier<PluginActivity> activity,
	String software,
	String gameVersion,
	String pluginVersion,
	String commandName
) {

	/**
	 * Lowercases the software name: Prism accepts only {@code paper}, {@code folia}, {@code velocity} or
	 * {@code bungeecord}, while the platforms report names such as {@code Paper} and {@code Velocity}.
	 */
	public PluginPlatform {
		software = software.toLowerCase(Locale.ROOT);
	}
}
