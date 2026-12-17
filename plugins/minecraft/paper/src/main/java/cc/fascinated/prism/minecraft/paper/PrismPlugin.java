package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.minecraft.command.PrismCommand;
import cc.fascinated.prism.minecraft.config.PluginConfig;
import cc.fascinated.prism.minecraft.destination.PrismClientDestination;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.collector.ServerCollectors;
import cc.fascinated.prism.minecraft.paper.collector.WorldTally;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership;
import cc.fascinated.prism.minecraft.paper.entry.ProxyLink;
import cc.fascinated.prism.minecraft.paper.listener.ActivityListener;
import cc.fascinated.prism.minecraft.paper.listener.PlayerListener;
import cc.fascinated.prism.minecraft.paper.listener.WorldListener;
import cc.fascinated.prism.minecraft.paper.platform.PaperConfigFile;
import cc.fascinated.prism.minecraft.paper.platform.PaperLog;
import cc.fascinated.prism.minecraft.paper.platform.PaperSender;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.platform.PluginSender;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Paper and Folia entry point. It wires the shared runtime to this server: the scheduler, the config file, the
 * {@code /prism} command, the proxy link channel and the join listener.
 */
public final class PrismPlugin extends JavaPlugin {

	private static final String COMMAND_NAME = "prism";
	private static final String RELOAD = "reload";

	private ServerTasks tasks;
	private PluginRuntime runtime;
	private EntryOwnership entryOwnership;
	private ProxyLink proxyLink;
	private ServerCollectors serverCollectors;

	@Override
	public void onEnable() {
		tasks = ServerTasks.create(this);
		PaperConfigFile configFile = new PaperConfigFile(getDataFolder().toPath().resolve("config.yml"));
		PaperLog log = new PaperLog(getLogger());
		WorldTally worldTally = new WorldTally();
		WorldListener worldListener = new WorldListener(worldTally);
		worldListener.registerLoadedWorlds();
		serverCollectors = new ServerCollectors(worldTally, ServerCollectors.tickReaderFor(this), () -> runtime == null ? 0 : runtime.trackedPlayers());
		PluginPlatform platform = new PluginPlatform(
			configFile,
			tasks,
			(config) -> openDestination(config, log),
			log,
			Clock.systemUTC(),
			() -> runtime == null ? PluginActivity.NONE : new PluginActivity(runtime.trackedPlayers(), Map.of()),
			Bukkit.getName(),
			Bukkit.getMinecraftVersion(),
			getPluginMeta().getVersion()
		);
		runtime = new PluginRuntime(platform);
		entryOwnership = new EntryOwnership(runtime, configFile, tasks, serverRoot());
		proxyLink = new ProxyLink(runtime, tasks, entryOwnership);

		Bukkit.getMessenger().registerIncomingPluginChannel(this, ProxyLink.CHANNEL, (channel, player, message) -> proxyLink.acceptMessage(message));
		PlayerListener playerListener = new PlayerListener(runtime, entryOwnership, proxyLink, tasks);
		getServer().getPluginManager().registerEvents(playerListener, this);
		getServer().getPluginManager().registerEvents(new ActivityListener(runtime), this);
		getServer().getPluginManager().registerEvents(worldListener, this);
		registerCommand();

		runtime.enable();
		entryOwnership.refresh();
		playerListener.reconcileOnlinePlayers();
	}

	/**
	 * Opens the Prism connection for a configuration and registers the server readings on it. The readings belong to the
	 * connection's scheduler, so a replacement connection registers them again.
	 *
	 * @param config the validated settings
	 * @param log receives connection problems
	 * @return the connection
	 */
	private PrismDestination openDestination(PluginConfig config, PaperLog log) {
		PrismClientDestination destination = PrismClientDestination.open(config, (error) -> log.warn("Prism connection problem: " + error.reason()));
		CollectorScheduler collectors = destination.collectors();
		serverCollectors.install(collectors, config.collectors());
		return destination;
	}

	@Override
	public void onDisable() {
		if (runtime != null) {
			runtime.disable();
		}
	}

	private void registerCommand() {
		PluginCommand command = getCommand(COMMAND_NAME);
		if (command == null) {
			throw new IllegalStateException("The " + COMMAND_NAME + " command is missing from plugin.yml.");
		}
		PrismCommand prismCommand = new PrismCommand(runtime);
		command.setExecutor((sender, bukkitCommand, label, arguments) -> {
			PaperSender prismSender = new PaperSender(sender, tasks);
			boolean reloading = arguments.length == 1 && RELOAD.equalsIgnoreCase(arguments[0]);
			if (reloading && (prismSender.isConsole() || prismSender.hasPermission(PluginSender.ADMIN_PERMISSION))) {
				entryOwnership.refresh();
			}
			prismCommand.execute(prismSender, arguments);
			return true;
		});
		command.setTabCompleter((sender, bukkitCommand, alias, arguments) -> prismCommand.suggest(new PaperSender(sender, tasks), arguments));
	}

	/**
	 * Returns the server's root folder. The data folder sits at {@code plugins/Prism}, so the root is two levels up.
	 *
	 * @return the server root
	 */
	private Path serverRoot() {
		return getDataFolder().getAbsoluteFile().getParentFile().getParentFile().toPath();
	}
}
