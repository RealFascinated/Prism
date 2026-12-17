package cc.fascinated.prism.minecraft.velocity;

import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.minecraft.config.DiskConfigStore;
import cc.fascinated.prism.minecraft.config.VelocityConfig;
import cc.fascinated.prism.minecraft.destination.PrismClientDestination;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.velocity.collector.ProxyOnlineCollector;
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

@Plugin(id = "prism", name = "Prism", version = PrismVelocity.VERSION, dependencies = {
	@Dependency(id = "floodgate", optional = true),
	@Dependency(id = "geyser", optional = true)
})
public final class PrismVelocity {

	static final String VERSION = "0.1.0";

	static final String COMMAND_NAME = "prismv";

	private final ProxyServer proxy;
	private final Logger logger;
	private final Path dataDirectory;
	private PluginRuntime<VelocityConfig> runtime;
	private NetworkListener network;
	private volatile ProxyOnlineCollector online;

	@Inject
	public PrismVelocity(ProxyServer proxy, Logger logger, @DataDirectory Path dataDirectory) {
		this.proxy = proxy;
		this.logger = logger;
		this.dataDirectory = dataDirectory;
	}

	@Subscribe
	public void onInitialize(ProxyInitializeEvent event) {
		VelocityLog log = new VelocityLog(logger);
		PluginPlatform<VelocityConfig> platform = new PluginPlatform<>(
			VelocityConfig.class,
			new DiskConfigStore(dataDirectory.resolve("config.yml")),
			new VelocityScheduler(proxy.getScheduler(), this),
			this::openDestination,
			null,
			log,
			Clock.systemUTC(),
			this::activity,
			"Velocity",
			null,
			VERSION,
			COMMAND_NAME
		);
		runtime = new PluginRuntime<>(platform);
		network = new NetworkListener(runtime, proxy::isShuttingDown, BedrockDetector.create(proxy.getPluginManager(), log));
		proxy.getChannelRegistrar().register(NetworkListener.LINK_CHANNEL);
		proxy.getEventManager().register(this, network);
		VelocityCommands.register(proxy.getPluginManager().ensurePluginContainer(this), proxy, runtime, COMMAND_NAME);
		runtime.enable();
	}

	@Subscribe
	public EventTask onShutdown(ProxyShutdownEvent event) {
		if (runtime == null) {
			return null;
		}
		proxy.getChannelRegistrar().unregister(NetworkListener.LINK_CHANNEL);
		return EventTask.resumeWhenComplete(runtime.disable());
	}

	private PrismClientDestination openDestination(VelocityConfig config) {
		PrismClientDestination destination = PrismClientDestination.open(config,
			error -> logger.warn("Prism connection problem: {}", error.reason()));
		ProxyOnlineCollector collector = new ProxyOnlineCollector(network::onlineCount, runtime::exportsEnabled);
		online = collector;
		destination.collectors().register("online", collector,
			new CollectorOptions(config.collectors.online.enabled, config.collectors.online.interval, Duration.ofSeconds(2), 1));
		return destination;
	}

	private PluginActivity activity() {
		ProxyOnlineCollector collector = online;
		return new PluginActivity(network.onlineCount(),
			runtime.serverId() == null || collector == null ? Map.of() : collector.readings());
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
