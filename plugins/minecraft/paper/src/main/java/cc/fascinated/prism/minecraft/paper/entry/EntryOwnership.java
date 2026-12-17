package cc.fascinated.prism.minecraft.paper.entry;

import cc.fascinated.prism.minecraft.config.PluginConfig;
import cc.fascinated.prism.minecraft.config.PluginConfigFile;
import cc.fascinated.prism.minecraft.config.PluginConfigLoad;
import cc.fascinated.prism.minecraft.config.PluginConfigLoader;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

/**
 * Decides whether this Paper server reports player joins itself. A server behind a proxy that forwards players must not
 * report them, because the proxy already reports the entry. Paper's own settings tell which case applies, so they are
 * read off the server thread and parsed with a size bound.
 */
public final class EntryOwnership {

	/** The largest settings file read. Paper's real files are far smaller; a bigger one is treated as unreadable. */
	public static final long MAX_SETTINGS_BYTES = 1024L * 1024L;

	private static final String PAPER_GLOBAL_FILE = "config/paper-global.yml";
	private static final String SPIGOT_FILE = "spigot.yml";
	private static final String ENTRY_REPORTING_SETTING = "entry-reporting";

	private final PluginRuntime runtime;
	private final PluginConfigFile configFile;
	private final PluginScheduler scheduler;
	private final Path serverRoot;
	private volatile Decision decision;
	private PluginFault shownGuidance;

	/**
	 * Creates the resolver. Nothing is read until {@link #refresh()}.
	 *
	 * @param runtime receives the setup guidance shown to admins
	 * @param configFile the plugin's config file, read for the entry-reporting mode
	 * @param scheduler runs the file reads off the server thread
	 * @param serverRoot the server's root folder, which holds {@code config/} and {@code spigot.yml}
	 */
	public EntryOwnership(PluginRuntime runtime, PluginConfigFile configFile, PluginScheduler scheduler, Path serverRoot) {
		this.runtime = runtime;
		this.configFile = configFile;
		this.scheduler = scheduler;
		this.serverRoot = serverRoot;
	}

	/**
	 * Returns what this server decided, or null while the first resolution has not finished. Callers treat null as
	 * "do not report".
	 *
	 * @return the current decision, or null before the first resolution
	 */
	public Decision decision() {
		return decision;
	}

	/**
	 * Resolves the decision again in the background, for example after a reload changes the entry-reporting mode.
	 */
	public void refresh() {
		scheduler.runAsync(this::resolve);
	}

	/**
	 * Reads the config and Paper's settings, then publishes the decision and its guidance. Runs off the server thread.
	 * The guidance replaces an earlier one only when it changes, so a proxy notice set by {@link ProxyLink} survives a
	 * refresh that has no guidance to show.
	 */
	public synchronized void resolve() {
		PluginConfigLoad load = PluginConfigLoader.load(configFile);
		Decision resolved;
		if (load.config() == null) {
			resolved = Decision.DISABLED;
		} else {
			resolved = decide(readFlags(serverRoot), load.config().entryReporting(), load.config().geoEnabled());
		}
		decision = resolved;
		if (resolved.guidance() != null || shownGuidance != null) {
			runtime.setSetupNotice(resolved.guidance());
		}
		shownGuidance = resolved.guidance();
	}

	/**
	 * Applies the entry-reporting mode to what Paper's settings say. {@code on} and {@code off} override detection; a
	 * forwarded server never reports under {@code auto}, and a server whose settings cannot be read reports nothing under
	 * {@code auto} until the owner chooses.
	 *
	 * @param flags the forwarding flags read from Paper's settings
	 * @param mode the entry-reporting mode from config.yml
	 * @param geoEnabled whether the country lookup is on
	 * @return what this server should do with player joins
	 */
	public static Decision decide(ForwardingFlags flags, PluginConfig.EntryReporting mode, boolean geoEnabled) {
		Forwarding forwarding = flags.forwarding();
		if (mode == PluginConfig.EntryReporting.OFF) {
			return new Decision(false, false, forwarding, null);
		}
		if (forwarding != Forwarding.NONE) {
			PluginFault guidance = mode == PluginConfig.EntryReporting.ON ? forwardedWithOn() : null;
			return new Decision(false, false, forwarding, guidance);
		}
		if (mode == PluginConfig.EntryReporting.AUTO && flags.unresolved()) {
			return new Decision(false, false, Forwarding.NONE, unresolvedGuidance());
		}
		return new Decision(true, geoEnabled, Forwarding.NONE, null);
	}

	/**
	 * Reads the two forwarding flags from Paper's settings. A missing, unreadable, oversized or non-boolean value reads
	 * as {@link FlagState#UNKNOWN}; the file contents are never returned or logged.
	 *
	 * @param serverRoot the server's root folder
	 * @return the flags
	 */
	public static ForwardingFlags readFlags(Path serverRoot) {
		FlagState velocity = readFlag(serverRoot.resolve(PAPER_GLOBAL_FILE), "proxies", "velocity", "enabled");
		FlagState bungeecord = readFlag(serverRoot.resolve(SPIGOT_FILE), "settings", "bungeecord");
		return new ForwardingFlags(velocity, bungeecord);
	}

	private static FlagState readFlag(Path file, String... path) {
		if (!Files.isRegularFile(file)) {
			return FlagState.UNKNOWN;
		}
		try {
			if (Files.size(file) > MAX_SETTINGS_BYTES) {
				return FlagState.UNKNOWN;
			}
			String text = Files.readString(file, StandardCharsets.UTF_8);
			ConfigurationNode root = YamlConfigurationLoader.builder().buildAndLoadString(text);
			Object raw = root.node((Object[]) path).raw();
			if (raw instanceof Boolean enabled) {
				return enabled ? FlagState.ENABLED : FlagState.DISABLED;
			}
			return FlagState.UNKNOWN;
		} catch (IOException readFailure) {
			return FlagState.UNKNOWN;
		}
	}

	private static PluginFault unresolvedGuidance() {
		return new PluginFault(PluginFault.Kind.SETUP, ENTRY_REPORTING_SETTING,
			"Prism could not read this server's proxy settings, so player joins are not sent. Set entry-reporting to on for a server players connect to directly, or to off behind a proxy, then run /prism reload.");
	}

	private static PluginFault forwardedWithOn() {
		return new PluginFault(PluginFault.Kind.SETUP, ENTRY_REPORTING_SETTING,
			"entry-reporting is on, but this server sits behind a proxy that forwards players, so player joins are not sent. Set entry-reporting to auto or off, then run /prism reload.");
	}

	/**
	 * Which proxy forwards players to this server, as far as Paper's settings show.
	 */
	public enum Forwarding {
		/** No proxy forwards players. */
		NONE,
		/** Modern Velocity forwarding is on. The proxy's link message can be trusted. */
		VELOCITY_MODERN,
		/** Legacy BungeeCord forwarding is on. The link message is never trusted. */
		BUNGEECORD_LEGACY
	}

	/**
	 * One flag as read from Paper's settings.
	 */
	public enum FlagState {
		ENABLED,
		DISABLED,
		/** The setting is missing, unreadable, oversized or not a boolean. */
		UNKNOWN
	}

	/**
	 * The two forwarding flags Paper exposes.
	 *
	 * @param velocity {@code proxies.velocity.enabled} from {@code config/paper-global.yml}
	 * @param bungeecord {@code settings.bungeecord} from {@code spigot.yml}
	 */
	public record ForwardingFlags(FlagState velocity, FlagState bungeecord) {

		/**
		 * Returns the forwarding that applies. Either flag enabled means forwarding; modern Velocity wins when both are on.
		 *
		 * @return the forwarding kind
		 */
		public Forwarding forwarding() {
			if (velocity == FlagState.ENABLED) {
				return Forwarding.VELOCITY_MODERN;
			}
			if (bungeecord == FlagState.ENABLED) {
				return Forwarding.BUNGEECORD_LEGACY;
			}
			return Forwarding.NONE;
		}

		/**
		 * Tells whether auto detection cannot decide: no forwarding is on, but a flag could not be read.
		 *
		 * @return true when a flag is unknown and nothing is forwarded
		 */
		public boolean unresolved() {
			return forwarding() == Forwarding.NONE && (velocity == FlagState.UNKNOWN || bungeecord == FlagState.UNKNOWN);
		}
	}

	/**
	 * What this server does with player joins.
	 *
	 * @param reportsDirectEntries whether this server sends {@code network.join} for each accepted player
	 * @param countryInput whether the player's address may be sent for the country lookup
	 * @param forwarding the proxy that forwards players to this server, or {@link Forwarding#NONE}
	 * @param guidance the setup problem to show admins, or null when there is none
	 */
	public record Decision(boolean reportsDirectEntries, boolean countryInput, Forwarding forwarding, PluginFault guidance) {

		/** The decision before any settings are known, and when the config file is unusable. */
		public static final Decision DISABLED = new Decision(false, false, Forwarding.NONE, null);

		/**
		 * Tells whether a proxy link message from this server's proxy may be trusted, which is only true for modern
		 * Velocity forwarding.
		 *
		 * @return true when link messages are trusted
		 */
		public boolean trustsLinks() {
			return forwarding == Forwarding.VELOCITY_MODERN;
		}
	}
}
