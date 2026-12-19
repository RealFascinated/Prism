package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.Histogram;
import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.collector.HeapCollector;
import cc.fascinated.prism.minecraft.config.PaperCollectorsSection;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import java.time.Duration;
import java.util.function.IntSupplier;
import org.bukkit.plugin.Plugin;

/**
 * Registers the server readings on a connection's collector scheduler. Each reading runs on its own interval; the series
 * caps follow from the limits the readings enforce, so a full round never overflows the cap.
 */
public final class ServerCollectors {

	/** The histogram of every Paper tick duration, in milliseconds. Folia has no global tick, so it never fills. */
	public static final String MSPT = "minecraft.mspt";

	private static final String FOLIA_TICKS = "cc.fascinated.prism.minecraft.paper.collector.FoliaTicks";
	private static final String HEAP_USED = "minecraft.heap_used_bytes";
	private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
	private static final Duration WORLD_SIZE_TIMEOUT = Duration.ofMinutes(10);
	/** Totals plus two series per world now, and two more per world that disappears in the same round. */
	private static final int WORLD_SERIES_CAP = 2 + 4 * WorldCollector.MAX_WORLDS;
	/** Two series, collections and time, for each garbage collector; a JVM has a handful of them. */
	private static final int GC_SERIES_CAP = 16;

	private final WorldTally tally;
	private final TickReader tickReader;
	private final IntSupplier onlinePlayers;
	private final TickDurationListener tickDurations = new TickDurationListener();

	/**
	 * Creates the registrations' shared state.
	 *
	 * @param tally the counts the world listener keeps
	 * @param tickReader the platform's tick reading
	 * @param onlinePlayers the number of players joined on this server
	 */
	public ServerCollectors(WorldTally tally, TickReader tickReader, IntSupplier onlinePlayers) {
		this.tally = tally;
		this.tickReader = tickReader;
		this.onlinePlayers = onlinePlayers;
	}

	/**
	 * Picks the tick reading for the running server. Folia's class is loaded only when Folia is running, so Paper never
	 * links it.
	 *
	 * @param plugin the owning plugin, passed to the Folia reading
	 * @return the reading for this server
	 * @throws IllegalStateException when Folia is running but its reading cannot start
	 */
	public static TickReader tickReaderFor(Plugin plugin) {
		if (!ServerTasks.isFolia()) {
			return new PaperTickReader();
		}
		try {
			return (TickReader) Class.forName(FOLIA_TICKS, true, ServerCollectors.class.getClassLoader())
				.getConstructor(Plugin.class)
				.newInstance(plugin);
		} catch (ReflectiveOperationException failure) {
			throw new IllegalStateException("Folia tick readings could not start.", failure);
		}
	}

	/**
	 * Registers the listeners the readings need on the server. Folia has no global tick, so its tick listener is not
	 * registered and mspt is not reported there.
	 *
	 * @param plugin the owning plugin, which the listeners are registered under
	 */
	public void registerListeners(Plugin plugin) {
		if (!ServerTasks.isFolia()) {
			plugin.getServer().getPluginManager().registerEvents(tickDurations, plugin);
		}
	}

	/**
	 * Registers every reading with its configured interval. Disabled readings are registered too, so the status shows them.
	 * The tick durations are recorded into the histogram only while the ticks reading is enabled.
	 *
	 * @param scheduler the connection's collector scheduler
	 * @param msptHistogram the connection's histogram of tick durations, named {@link #MSPT}
	 * @param settings the collector settings from config.yml
	 */
	public void install(CollectorScheduler scheduler, Histogram msptHistogram, PaperCollectorsSection settings) {
		tickDurations.attach(settings.ticks.enabled ? msptHistogram::record : null);
		register(scheduler, "online", new OnlineCollector(onlinePlayers), settings.online.enabled, settings.online.interval, READ_TIMEOUT, 1);
		register(scheduler, "ticks", new TickCollector(tickReader), settings.ticks.enabled, settings.ticks.interval, READ_TIMEOUT, 2);
		register(scheduler, "memory", new HeapCollector(HEAP_USED), settings.memory.enabled, settings.memory.interval, READ_TIMEOUT, 1);
		register(scheduler, "gc", new GcCollector(GcCollector::readJvmCollectors), settings.gc.enabled, settings.gc.interval, READ_TIMEOUT,
			GC_SERIES_CAP);
		register(scheduler, "worlds", new WorldCollector(tally), settings.worlds.enabled, settings.worlds.interval, READ_TIMEOUT, WORLD_SERIES_CAP);
		register(scheduler, "mobs", new MobCollector(tally, settings.mobs.maxTypes), settings.mobs.enabled, settings.mobs.interval,
			READ_TIMEOUT, 2 * settings.mobs.maxTypes + 2);
		register(scheduler, "world-size", new WorldSizeCollector(tally), settings.worldSize.enabled, settings.worldSize.interval,
			WORLD_SIZE_TIMEOUT, WorldCollector.MAX_WORLDS);
	}

	private static <T> void register(CollectorScheduler scheduler, String name, Collector<T> collector, boolean enabled, Duration interval,
		Duration timeout, int seriesCap) {
		scheduler.register(name, collector, new CollectorOptions(enabled, interval, timeout, seriesCap));
	}
}
