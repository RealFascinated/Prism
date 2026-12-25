package cc.fascinated.prism.analytics.ingest.dto;

/**
 * A metric point that was excluded from the insert. Rejections are non-retryable.
 *
 * @param index   position of the point in the request's {@code metrics} array
 * @param code    stable rejection code, e.g. {@code invalid_window}
 * @param message human-readable explanation
 */
public record RejectedMetric(int index, String code, String message) {
}
