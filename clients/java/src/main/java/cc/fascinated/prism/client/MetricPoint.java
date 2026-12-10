package cc.fascinated.prism.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;
import java.util.Map;

/**
 * One aggregated series for one window, as it goes over the wire. Hand written until the generated
 * model of the ingest request has metrics.
 *
 * @param name metric name
 * @param kind counter, gauge or histogram
 * @param labels the label set of the series
 * @param start window start in epoch milliseconds
 * @param end window end in epoch milliseconds
 * @param value the increase of a counter or the last value of a gauge, null for histograms
 * @param histogram the observations of a histogram, null otherwise
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record MetricPoint(String name, Kind kind, Map<String, String> labels, long start, long end, Double value, HistogramData histogram) {

	/** The kind of a metric, serialized in lower case. */
	enum Kind {
		COUNTER,
		GAUGE,
		HISTOGRAM;

		@JsonValue
		String wireName() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * The observations of one histogram window.
	 *
	 * @param count how many values were recorded
	 * @param sum the sum of the values
	 * @param min the smallest value
	 * @param max the largest value
	 * @param zero how many values were zero or below
	 * @param buckets bucket index as text to how many positive values it holds
	 */
	record HistogramData(long count, double sum, double min, double max, long zero, Map<String, Long> buckets) {
	}
}
