package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.common.exception.ApiException;
import org.springframework.http.HttpStatus;

/**
 * The metric-not-found failure that the catalogue and the cleanup service both report, so a missing metric reads the same
 * whichever one noticed it.
 */
final class MetricErrors {

	/**
	 * The exception for a metric the project does not have.
	 *
	 * @param metric the metric name the caller asked for
	 * @return a 404 {@code metric_not_found} exception
	 */
	static ApiException metricNotFound(String metric) {
		return new ApiException(HttpStatus.NOT_FOUND, "metric_not_found", "No metric named " + metric + " in this project");
	}
}
