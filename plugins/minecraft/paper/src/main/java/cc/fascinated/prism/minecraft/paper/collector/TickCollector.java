package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * Publishes {@code minecraft.tps} and {@code minecraft.region_tps_min} for whichever the platform reads. Tick durations
 * are not sampled here: {@link TickDurationListener} records every one of them.
 */
final class TickCollector implements Collector<TickSnapshot> {

	private static final String TPS = "minecraft.tps";
	private static final String REGION_TPS_MINIMUM = "minecraft.region_tps_min";

	private final TickReader reader;

	/**
	 * Creates the collector.
	 *
	 * @param reader the platform's tick reading
	 */
	TickCollector(TickReader reader) {
		this.reader = reader;
	}

	@Override
	public CompletionStage<TickSnapshot> collect() {
		return reader.read();
	}

	@Override
	public void publish(TickSnapshot snapshot, MetricSink sink) {
		if (snapshot.tps() != null) {
			sink.reading(TPS, Map.of(), snapshot.tps());
		}
		if (snapshot.regionTpsMinimum() != null) {
			sink.reading(REGION_TPS_MINIMUM, Map.of(), snapshot.regionTpsMinimum());
		}
	}
}
