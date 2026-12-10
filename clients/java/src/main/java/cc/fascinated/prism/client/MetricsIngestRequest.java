package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.model.IngestRequest;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * The generated ingest request plus the metrics array. Delete this class once the generated
 * {@link IngestRequest} has a {@code metrics} property.
 */
final class MetricsIngestRequest extends IngestRequest {

	private final List<MetricPoint> metrics;

	MetricsIngestRequest(List<MetricPoint> metrics) {
		this.metrics = metrics.isEmpty() ? null : metrics;
	}

	/**
	 * @return the metric points of this request, or null when there are none
	 */
	@JsonProperty("metrics")
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public List<MetricPoint> getMetrics() {
		return metrics;
	}
}
