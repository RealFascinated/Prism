package cc.fascinated.prism.analytics.ingest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * An event that was excluded from the insert. Rejections are non-retryable.
 *
 * @param index   position of the event in the request's {@code events} array
 * @param code    stable rejection code, e.g. {@code invalid_event_name}
 * @param message human-readable explanation
 */
public record RejectedEvent(
	@JsonProperty("index") int index,
	@JsonProperty("code") String code,
	@JsonProperty("message") String message) {
}
