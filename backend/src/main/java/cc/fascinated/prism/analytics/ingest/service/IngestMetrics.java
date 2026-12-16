package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.common.metrics.MeterNames;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Counts what the ingest endpoint receives across all projects, for Prism's own metrics. Per-project figures are the
 * usage counters; these are instance-wide and tagged only by the bounded rejection codes.
 */
@Component
public class IngestMetrics {

	private final MeterRegistry registry;

	public IngestMetrics(MeterRegistry registry) {
		this.registry = registry;
	}

	/**
	 * Counts one authenticated ingest request.
	 *
	 * @param rawBytes size of the request body after decompression
	 */
	public void recordBatch(long rawBytes) {
		registry.counter(MeterNames.INGEST_BATCHES).increment();
		registry.counter(MeterNames.INGEST_BYTES).increment(rawBytes);
	}

	/**
	 * Counts the outcome of validating one batch.
	 *
	 * @param accepted how many events were accepted
	 * @param rejected the events that were refused
	 */
	public void recordEvents(int accepted, List<RejectedEvent> rejected) {
		registry.counter(MeterNames.INGEST_EVENTS).increment(accepted);
		for (RejectedEvent event : rejected) {
			registry.counter(MeterNames.INGEST_REJECTED, "code", event.code()).increment();
		}
	}

	/**
	 * Counts a batch that was refused as a whole, for example a body that is not valid JSON or is too large; its
	 * events are not counted individually.
	 *
	 * @param code the stable code of the error returned to the caller
	 */
	public void recordBatchRejected(String code) {
		registry.counter(MeterNames.INGEST_BATCHES_REJECTED, "code", code).increment();
	}

	/**
	 * Counts the metric points of one batch that were refused.
	 *
	 * @param rejected the metric points that were refused
	 */
	public void recordMetricsRejected(List<RejectedMetric> rejected) {
		for (RejectedMetric metric : rejected) {
			registry.counter(MeterNames.INGEST_METRICS_REJECTED, "code", metric.code()).increment();
		}
	}
}
