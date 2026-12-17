package cc.fascinated.prism.minecraft.velocity.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

public final class ProxyOnlineCollector implements Collector<OptionalInt> {

	private final IntSupplier onlinePlayers;
	private final BooleanSupplier exportsEnabled;
	private volatile Integer lastReading;

	public ProxyOnlineCollector(IntSupplier onlinePlayers, BooleanSupplier exportsEnabled) {
		this.onlinePlayers = onlinePlayers;
		this.exportsEnabled = exportsEnabled;
	}

	@Override
	public CompletionStage<OptionalInt> collect() {
		return CompletableFuture.completedFuture(exportsEnabled.getAsBoolean()
			? OptionalInt.of(onlinePlayers.getAsInt()) : OptionalInt.empty());
	}

	@Override
	public void publish(OptionalInt snapshot, MetricSink sink) {
		if (snapshot.isPresent()) {
			int count = snapshot.getAsInt();
			sink.gauge("minecraft.proxy_online", Map.of(), count);
			lastReading = count;
		}
	}

	public Map<String, String> readings() {
		Integer reading = lastReading;
		return reading == null ? Map.of() : Map.of("online", reading.toString());
	}
}
