package cc.fascinated.prism.analytics.ingest.dto;

/**
 * An event that was excluded from the insert. Rejections are non-retryable.
 *
 * @param index   position of the event in the request's {@code events} array
 * @param code    stable rejection code, e.g. {@code invalid_event_name}
 * @param message human-readable explanation
 */
public record RejectedEvent(int index, String code, String message) {
}
