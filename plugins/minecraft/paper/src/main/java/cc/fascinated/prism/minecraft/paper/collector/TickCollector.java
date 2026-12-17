package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/** Publishes {@code minecraft.tps}, {@code minecraft.mspt} and {@code minecraft.region_tps_min} for whichever the platform reads. */
final class TickCollector implements Collector<TickSnapshot> {

	private static final String TPS = "minecraft.tps";
	private static final String MSPT = "minecraft.mspt";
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
			sink.gauge(TPS, Map.of(), snapshot.tps());
		}
		if (snapshot.msptMillis() != null) {
			sink.gauge(MSPT, Map.of(), snapshot.msptMillis());
		}
		if (snapshot.regionTpsMinimum() != null) {
			sink.gauge(REGION_TPS_MINIMUM, Map.of(), snapshot.regionTpsMinimum());
		}
	}
}
