package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.lifecycle.IdleActivitySource;
import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.config.DiskConfigStore;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.destination.PrismClientDestination;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.BedrockDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.collector.ServerCollectors;
import cc.fascinated.prism.minecraft.paper.collector.WorldTally;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership;
import cc.fascinated.prism.minecraft.paper.entry.ProxyLink;
import cc.fascinated.prism.minecraft.paper.listener.ActivityListener;
import cc.fascinated.prism.minecraft.paper.listener.PlayerListener;
import cc.fascinated.prism.minecraft.paper.listener.WorldListener;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import cc.fascinated.prism.minecraft.paper.update.PaperUpdateInstaller;
import cc.fascinated.prism.minecraft.paper.vote.NuVotifierVotes;
import cc.fascinated.prism.minecraft.paper.vote.VotePlayers;
import cc.fascinated.prism.minecraft.platform.JavaUtilLog;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.update.PluginUpdates;
import cc.fascinated.prism.minecraft.update.RunningJar;
import cc.fascinated.prism.minecraft.update.UpdateService;
import cc.fascinated.prism.minecraft.vote.VoteRecorder;
import cc.fascinated.prism.minecraft.vote.VoteTally;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.leangen.geantyref.TypeToken;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.SenderMapper;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.parser.standard.EnumParser;

/**
 * Paper and Folia entry point. It wires the shared runtime to this server: the scheduler, the config file, the
 * {@code /prism} command, the proxy link channel and the join listener.
 */
public final class PrismPlugin extends JavaPlugin {

	static final String COMMAND_NAME = "prism";

	private ServerTasks tasks;
	private PluginRuntime<PaperConfig> runtime;
	private UpdateService updateService;
	private EntryOwnership entryOwnership;
	private ProxyLink proxyLink;
	private ServerCollectors serverCollectors;
	private PingCollector pingCollector;
	private Runnable cancelPingReadings;
	private VoteRecorder voteRecorder;
	private boolean votesInstalled;

	@Override
	public void onEnable() {
		tasks = ServerTasks.create(this);
		DiskConfigStore configStore = new DiskConfigStore(getDataFolder().toPath().resolve("config.yml"));
		JavaUtilLog log = new JavaUtilLog(getLogger());
		voteRecorder = new VoteRecorder(VotePlayers::resolve, (point) -> runtime.reportBackendPoint(point));
		WorldTally worldTally = new WorldTally();
		WorldListener worldListener = new WorldListener(worldTally);
		worldListener.registerLoadedWorlds();
		serverCollectors = new ServerCollectors(worldTally, ServerCollectors.tickReaderFor(this), () -> runtime.trackedPlayers());
		pingCollector = new PingCollector();
		PluginPlatform<PaperConfig> platform = new PluginPlatform<>(
			PaperConfig.class,
			configStore,
			tasks,
			(config) -> openDestination(config, log),
			(destination, config) -> new BackendLifecycle(destination, new IdleActivitySource(config.sessions().afkTimeout),
				config.sessions().rejoinGrace, pingCollector::heartbeatProperties),
			log,
			Clock.systemUTC(),
			() -> new PluginActivity(runtime.trackedPlayers(), Map.of(), voteTally()),
			ServerSoftware.name(),
			Bukkit.getMinecraftVersion(),
			getPluginMeta().getVersion(),
			COMMAND_NAME
		);
		runtime = new PluginRuntime<>(platform);
		entryOwnership = new EntryOwnership(runtime, tasks, serverRoot());
		proxyLink = new ProxyLink(runtime, tasks, entryOwnership, this::tellOnlineAdmins);

		runtime.enable();
		// Decided before the listeners are registered, so no join is handled while the decision is still missing.
		entryOwnership.resolve();

		Bukkit.getMessenger().registerIncomingPluginChannel(this, ProxyLinkMessage.CHANNEL, (channel, player, message) -> proxyLink.acceptMessage(message));
		PlayerListener playerListener = new PlayerListener(runtime, entryOwnership, proxyLink, tasks,
			BedrockDetector.create(getServer().getPluginManager().getPlugin("floodgate") != null,
			getServer().getPluginManager().getPlugin("Geyser-Spigot") != null, log), pingCollector);
		getServer().getPluginManager().registerEvents(playerListener, this);
		serverCollectors.registerListeners(this);
		getServer().getPluginManager().registerEvents(new ActivityListener(runtime), this);
		getServer().getPluginManager().registerEvents(worldListener, this);
		if (getServer().getPluginManager().getPlugin(NuVotifierVotes.PLUGIN_NAME) != null) {
			getServer().getPluginManager().registerEvents(new NuVotifierVotes(voteRecorder, tasks), this);
			votesInstalled = true;
		} else {
			log.info("Vote tracking is idle because no vote plugin is installed.");
		}
		registerCommand();

		playerListener.reconcileOnlinePlayers();
		cancelPingReadings = pingCollector.start(tasks);
		startUpdates(log);
	}

	private void tellOnlineAdmins() {
		for (Player player : Bukkit.getOnlinePlayers()) {
			tasks.runOnSenderThread(player, () -> runtime.notifyAdmin(player.hasPermission(PrismCommands.ADMIN_PERMISSION),
				player::sendMessage));
		}
	}

	/**
	 * Starts the update checks when the config enables them. The checks need the Prism address from a valid config, so a
	 * server that starts with an invalid config checks for updates from its next valid start.
	 *
	 * @param log receives update problems
	 */
	private void startUpdates(JavaUtilLog log) {
		Path pluginsDirectory = getDataFolder().getAbsoluteFile().getParentFile().toPath();
		PaperUpdateInstaller installer = new PaperUpdateInstaller(RunningJar.locate(PrismPlugin.class), pluginsDirectory);
		updateService = PluginUpdates.start(runtime.config(), tasks, log, getDataFolder().toPath(), installer, "paper",
			getPluginMeta().getVersion(), runtime::reportUpdateReady).orElse(null);
	}

	/**
	 * Opens the Prism connection for a configuration and registers the server readings on it. The readings belong to the
	 * connection's scheduler, so a replacement connection registers them again.
	 *
	 * @param config the validated settings
	 * @param log receives connection problems
	 * @return the connection
	 */
	private PrismDestination openDestination(PaperConfig config, JavaUtilLog log) {
		PrismClientDestination destination = PrismClientDestination.open(config, (error) -> log.warn("Prism connection problem: " + error.message()));
		CollectorScheduler collectors = destination.collectors();
		serverCollectors.install(collectors, destination.histogram(ServerCollectors.MSPT, Map.of()), config.collectors);
		return destination;
	}

	@Override
	public void onDisable() {
		if (cancelPingReadings != null) {
			cancelPingReadings.run();
		}
		if (updateService != null) {
			updateService.stop();
		}
		if (runtime != null) {
			// Paper closes the plugin classloader once onDisable returns, so the connection must finish closing first.
			runtime.disable().join();
		}
	}

	private void registerCommand() {
		SenderMapper<CommandSourceStack, PaperCommandSender> senderMapper = SenderMapper.create(
			stack -> new PaperCommandSender(stack, tasks),
			PaperCommandSender::stack
		);
		PaperCommandManager<PaperCommandSender> manager = PaperCommandManager.builder(senderMapper)
			.executionCoordinator(ExecutionCoordinator.simpleCoordinator())
			.buildOnEnable(this);
		manager.brigadierManager().registerMapping(new TypeToken<EnumParser<PaperCommandSender, ?>>() {},
			mapping -> mapping.toConstant(StringArgumentType.greedyString()).cloudSuggestions());
		PrismCommands.register(manager, COMMAND_NAME, runtime, entryOwnership::refresh);
	}

	private record PaperCommandSender(CommandSourceStack stack, ServerTasks tasks) implements PrismCommands.Sender {

		@Override
		public boolean isConsole() {
			return stack.getSender() instanceof ConsoleCommandSender;
		}

		@Override
		public void reply(Component message) {
			tasks.runOnSenderThread(stack.getSender(), () -> {
				if (isConsole()) {
					stack.getSender().sendMessage(PlainTextComponentSerializer.plainText().serialize(message));
				} else {
					stack.getSender().sendMessage(message);
				}
			});
		}
	}

	/**
	 * Returns the vote counts for the status command.
	 *
	 * @return the counts, or {@link VoteTally#NOT_INSTALLED} when no vote plugin is installed
	 */
	private VoteTally voteTally() {
		return votesInstalled ? voteRecorder.tally() : VoteTally.NOT_INSTALLED;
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
