package cc.fascinated.prism.minecraft.paper.collector;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Bukkit;

/**
 * Paper's tick reading. {@link Bukkit#getTPS()} and {@link Bukkit#getAverageTickTime()} are plain reads of values the
 * tick loop publishes, so they are safe to call from a collector thread. Never loaded on Folia.
 */
final class PaperTickReader implements TickReader {

	/** Index 0 of Paper's TPS array is the one-minute average. */
	private static final int ONE_MINUTE_INDEX = 0;

	@Override
	public CompletionStage<TickSnapshot> read() {
		double[] tps = Bukkit.getTPS();
		Double oneMinuteTps = tps.length > ONE_MINUTE_INDEX ? tps[ONE_MINUTE_INDEX] : null;
		return CompletableFuture.completedFuture(new TickSnapshot(oneMinuteTps, Bukkit.getAverageTickTime(), null));
	}
}
