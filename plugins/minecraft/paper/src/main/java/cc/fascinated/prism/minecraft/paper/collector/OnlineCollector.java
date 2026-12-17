package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.IntSupplier;

/** Publishes {@code minecraft.online}, the players this server has joined. */
final class OnlineCollector implements Collector<Integer> {

	private static final String ONLINE = "minecraft.online";

	private final IntSupplier onlinePlayers;

	/**
	 * Creates the collector.
	 *
	 * @param onlinePlayers the number of players joined on this server
	 */
	OnlineCollector(IntSupplier onlinePlayers) {
		this.onlinePlayers = onlinePlayers;
	}

	@Override
	public CompletionStage<Integer> collect() {
		return CompletableFuture.completedFuture(onlinePlayers.getAsInt());
	}

	@Override
	public void publish(Integer snapshot, MetricSink sink) {
		sink.gauge(ONLINE, Map.of(), snapshot);
	}
}
