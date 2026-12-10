package cc.fascinated.prism.analytics.ingest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A metric point that was excluded from the insert. Rejections are non-retryable.
 *
 * @param index   position of the point in the request's {@code metrics} array
 * @param code    stable rejection code, e.g. {@code invalid_window}
 * @param message human-readable explanation
 */
public record RejectedMetric(
	@JsonProperty("index") int index,
	@JsonProperty("code") String code,
	@JsonProperty("message") String message) {
}
