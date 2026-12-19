package cc.fascinated.prism.minecraft.bungee;

import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.minecraft.build.PluginVersion;
import cc.fascinated.prism.minecraft.bungee.command.BungeeCommands;
import cc.fascinated.prism.minecraft.bungee.listener.NetworkListener;
import cc.fascinated.prism.minecraft.bungee.platform.BungeeScheduler;
import cc.fascinated.prism.minecraft.config.BungeeConfig;
import cc.fascinated.prism.minecraft.config.DiskConfigStore;
import cc.fascinated.prism.minecraft.destination.PrismClientDestination;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.proxy.ProxyOnlineCollector;
import cc.fascinated.prism.minecraft.update.PluginUpdates;
import cc.fascinated.prism.minecraft.update.ProxyUpdateInstaller;
import cc.fascinated.prism.minecraft.update.RunningJar;
import cc.fascinated.prism.minecraft.update.UpdateService;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.logging.Logger;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.plugin.Plugin;

/**
 * The BungeeCord and Waterfall plugin entry point. The proxy is the only server that reports network entries; its
 * backends keep reporting their own facts.
 */
public final class PrismBungee extends Plugin {

	static final String COMMAND_NAME = "prismb";

	private PluginRuntime<BungeeConfig> runtime;
	private NetworkListener network;
	private volatile ProxyOnlineCollector online;
	private volatile boolean shuttingDown;
	private UpdateService updates;

	@Override
	public void onEnable() {
		ProxyServer proxy = getProxy();
		BungeeLog log = new BungeeLog(getLogger());
		BungeeScheduler scheduler = new BungeeScheduler(proxy.getScheduler(), this);
		PluginPlatform<BungeeConfig> platform = new PluginPlatform<>(
			BungeeConfig.class,
			new DiskConfigStore(getDataFolder().toPath().resolve("config.yml")),
			scheduler,
			this::openDestination,
			null,
			log,
			Clock.systemUTC(),
			this::activity,
			"BungeeCord",
			null,
			PluginVersion.VERSION,
			COMMAND_NAME
		);
		runtime = new PluginRuntime<>(platform);
		network = new NetworkListener(runtime, () -> shuttingDown, BedrockDetector.create(proxy.getPluginManager(), log));
		proxy.registerChannel(ProxyLinkMessage.CHANNEL);
		proxy.getPluginManager().registerListener(this, network);
		BungeeCommands.register(this, runtime, COMMAND_NAME);
		runtime.enable();
		ProxyUpdateInstaller installer = new ProxyUpdateInstaller(RunningJar.locate(PrismBungee.class), log, Runtime.getRuntime()::addShutdownHook);
		updates = PluginUpdates.start(runtime.config(), scheduler, log, getDataFolder().toPath(), installer, "bungeecord",
			PluginVersion.VERSION, runtime::reportUpdateReady).orElse(null);
	}

	@Override
	public void onDisable() {
		if (runtime == null) {
			return;
		}
		shuttingDown = true;
		if (updates != null) {
			updates.stop();
		}
		getProxy().unregisterChannel(ProxyLinkMessage.CHANNEL);
		runtime.disable().join();
	}

	private PrismClientDestination openDestination(BungeeConfig config) {
		PrismClientDestination destination = PrismClientDestination.open(config,
			error -> getLogger().warning("Prism connection problem: " + error.message()));
		ProxyOnlineCollector collector = new ProxyOnlineCollector(network::onlineCount, runtime::exportsEnabled);
		online = collector;
		destination.collectors().register("online", collector,
			new CollectorOptions(config.collectors.online.enabled, config.collectors.online.interval, Duration.ofSeconds(2), 1));
		return destination;
	}

	private PluginActivity activity() {
		ProxyOnlineCollector collector = online;
		return new PluginActivity(network.onlineCount(),
			runtime.serverId() == null || collector == null ? Map.of() : collector.readings(), null);
	}

	private record BungeeLog(Logger logger) implements PluginLog {

		@Override
		public void info(String message) {
			logger.info(message);
		}

		@Override
		public void warn(String message) {
			logger.warning(message);
		}
	}
}
