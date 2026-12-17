package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.PluginActivity;
import cc.fascinated.prism.minecraft.PluginPlatform;
import cc.fascinated.prism.minecraft.PluginRuntime;
import cc.fascinated.prism.minecraft.PluginSender;
import cc.fascinated.prism.minecraft.PrismClientDestination;
import cc.fascinated.prism.minecraft.PrismCommand;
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

	@Override
	public void onEnable() {
		tasks = ServerTasks.create(this);
		PaperConfigFile configFile = new PaperConfigFile(getDataFolder().toPath().resolve("config.yml"));
		PaperLog log = new PaperLog(getLogger());
		PluginPlatform platform = new PluginPlatform(
			configFile,
			tasks,
			(config) -> PrismClientDestination.open(config, (error) -> log.warn("Prism connection problem: " + error.reason())),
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
		getServer().getPluginManager().registerEvents(new PlayerListener(runtime, entryOwnership, proxyLink, tasks), this);
		getServer().getPluginManager().registerEvents(new ActivityListener(runtime), this);
		registerCommand();

		runtime.enable();
		entryOwnership.refresh();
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
