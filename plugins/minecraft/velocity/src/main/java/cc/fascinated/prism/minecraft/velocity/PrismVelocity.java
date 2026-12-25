package cc.fascinated.prism.minecraft.velocity;

import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.minecraft.build.PluginVersion;
import cc.fascinated.prism.minecraft.config.DiskConfigStore;
import cc.fascinated.prism.minecraft.config.ProxyConfig;
import cc.fascinated.prism.minecraft.destination.PrismClientDestination;
import cc.fascinated.prism.minecraft.entry.BedrockDetector;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.proxy.ProxyOnlineCollector;
import cc.fascinated.prism.minecraft.update.PluginUpdates;
import cc.fascinated.prism.minecraft.update.ProxyUpdateInstaller;
import cc.fascinated.prism.minecraft.update.RunningJar;
import cc.fascinated.prism.minecraft.update.UpdateService;
import cc.fascinated.prism.minecraft.velocity.command.VelocityCommands;
import cc.fascinated.prism.minecraft.velocity.listener.NetworkListener;
import cc.fascinated.prism.minecraft.velocity.platform.VelocityScheduler;
import com.google.inject.Inject;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;

@Plugin(id = "prism", name = "Prism", version = PluginVersion.VERSION, dependencies = {
	@Dependency(id = "floodgate", optional = true),
	@Dependency(id = "geyser", optional = true)
})
public final class PrismVelocity {

	static final String COMMAND_NAME = "prismv";

	private final ProxyServer proxy;
	private final Logger logger;
	private final Path dataDirectory;
	private PluginRuntime<ProxyConfig> runtime;
	private NetworkListener network;
	private volatile ProxyOnlineCollector online;
	private UpdateService updates;

	@Inject
	public PrismVelocity(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
		this.proxy = proxy;
		this.logger = logger;
		this.dataDirectory = dataDirectory;
	}

	@Subscribe
	public void onInitialize(ProxyInitializeEvent event) {
		VelocityLog log = new VelocityLog(logger);
		VelocityScheduler scheduler = new VelocityScheduler(proxy.getScheduler(), this);
		PluginPlatform<ProxyConfig> platform = new PluginPlatform<>(
			ProxyConfig.class,
			new DiskConfigStore(dataDirectory.resolve("config.yml")),
			scheduler,
			this::openDestination,
			null,
			log,
			Clock.systemUTC(),
			this::activity,
			"Velocity",
			null,
			PluginVersion.VERSION,
			COMMAND_NAME
		);
		runtime = new PluginRuntime<>(platform);
		network = new NetworkListener(runtime, proxy::isShuttingDown, BedrockDetector.create(proxy.getPluginManager().getPlugin("floodgate").isPresent(),
			proxy.getPluginManager().getPlugin("geyser").isPresent(), log));
		proxy.getChannelRegistrar().register(NetworkListener.LINK_CHANNEL);
		proxy.getEventManager().register(this, network);
		VelocityCommands.register(proxy.getPluginManager().ensurePluginContainer(this), proxy, runtime, COMMAND_NAME);
		runtime.enable();
		ProxyUpdateInstaller installer = new ProxyUpdateInstaller(RunningJar.locate(PrismVelocity.class), log, Runtime.getRuntime()::addShutdownHook);
		updates = PluginUpdates.start(runtime.config(), scheduler, log, dataDirectory, installer, "velocity",
			PluginVersion.VERSION, runtime::reportUpdateReady).orElse(null);
	}

	@Subscribe
	public EventTask onShutdown(ProxyShutdownEvent event) {
		if (runtime == null) {
			return null;
		}
		if (updates != null) {
			updates.stop();
		}
		proxy.getChannelRegistrar().unregister(NetworkListener.LINK_CHANNEL);
		return EventTask.resumeWhenComplete(runtime.disable());
	}

	private PrismClientDestination openDestination(ProxyConfig config) {
		PrismClientDestination destination = PrismClientDestination.open(config,
			error -> logger.warn("Prism connection problem: {}", error.message()));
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

	private record VelocityLog(Logger logger) implements PluginLog {

		@Override
		public void info(String message) {
			logger.info(message);
		}

		@Override
		public void warn(String message) {
			logger.warn(message);
		}
	}
}
