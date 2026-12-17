package cc.fascinated.prism.minecraft.paper.collector;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Folia's tick reading. Folia has no global TPS, so each online player's region is sampled on the player's own entity
 * scheduler and the lowest one-minute TPS among the samples is published. A sample that is retired or late is skipped.
 * Loaded reflectively by {@link ServerCollectors} on Folia only, so Paper never links this class.
 */
public final class FoliaTicks implements TickReader {

	/** Folia lists its region TPS as 5s, 15s, 1m, 5m and 15m, so one minute is index 2. */
	private static final int ONE_MINUTE_INDEX = 2;
	private static final Duration SAMPLE_TIMEOUT = Duration.ofSeconds(2);

	private final Plugin plugin;

	/**
	 * Creates the reading. Loaded reflectively by {@link ServerCollectors}, which passes the owning plugin.
	 *
	 * @param plugin the plugin that owns the scheduled samples
	 */
	public FoliaTicks(Plugin plugin) {
		this.plugin = plugin;
	}

	@Override
	public CompletionStage<TickSnapshot> read() {
		List<CompletableFuture<Double>> samples = Bukkit.getOnlinePlayers().stream()
			.map((player) -> sample(player))
			.toList();
		return CompletableFuture.allOf(samples.toArray(CompletableFuture[]::new))
			.thenApply((ignored) -> new TickSnapshot(null, null, lowest(samples)));
	}

	/**
	 * Reads the one-minute TPS of the region that owns the player's location, on the player's entity thread.
	 *
	 * @param player the player whose region is sampled
	 * @return the TPS, or a completed null when the sample is retired, has no region or is late
	 */
	private CompletableFuture<Double> sample(Player player) {
		CompletableFuture<Double> sample = new CompletableFuture<>();
		ScheduledTask task = player.getScheduler().run(plugin, (ignored) -> sample.complete(oneMinuteTps(player)), () -> sample.complete(null));
		if (task == null) {
			sample.complete(null);
		}
		return sample.orTimeout(SAMPLE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS).exceptionally((failure) -> null);
	}

	private static Double oneMinuteTps(Player player) {
		double[] regionTps = Bukkit.getServer().getRegionTPS(player.getLocation());
		if (regionTps == null || regionTps.length <= ONE_MINUTE_INDEX) {
			return null;
		}
		return regionTps[ONE_MINUTE_INDEX];
	}

	/**
	 * Picks the lowest successful sample. It runs only after every sample has completed.
	 *
	 * @param samples the completed samples
	 * @return the lowest TPS, or null when no sample succeeded
	 */
	private static Double lowest(List<CompletableFuture<Double>> samples) {
		return samples.stream()
			.map(CompletableFuture::join)
			.filter(Objects::nonNull)
			.min(Comparator.naturalOrder())
			.orElse(null);
	}
}
