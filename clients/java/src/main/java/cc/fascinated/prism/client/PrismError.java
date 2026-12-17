package cc.fascinated.prism.client;

/**
 * A problem the client could not resolve by itself, passed to the error listener. The client never
 * throws from its background worker, so this is the only place lost points are reported.
 *
 * @param reason what went wrong
 * @param message human readable detail
 * @param statusCode HTTP status of the failing response, or 0 when there was none
 * @param pointCount how many points were lost because of this error
 * @param cause the underlying exception, or null
 */
public record PrismError(Reason reason, String message, int statusCode, int pointCount, Throwable cause) {

	/** The kind of problem a {@link PrismError} reports. */
	public enum Reason {
		/** The queue was full, so the new point was dropped. */
		QUEUE_FULL,
		/** The server refused the whole batch with an error that retrying cannot fix. */
		BATCH_REJECTED,
		/** The server or network kept failing until the retries ran out. */
		RETRIES_EXHAUSTED,
		/** The server accepted the batch but rejected this single point. */
		POINT_REJECTED,
		/** The server refused a server registration. */
		REGISTRATION_REJECTED,
		/** The server was deleted in Prism: its ID is refused for good, so queued points are dropped and nothing more is sent. */
		SERVER_DELETED,
		/** The client was closed, so the point was not queued or could not be sent. */
		CLOSED,
		/** The point was not queued because it is missing or has too many properties after the default properties are added. */
		INVALID_POINT,
		/** A metric name, label or value was invalid and was dropped; a warning, no points were lost. */
		INVALID_METRIC,
		/** A metric has more label sets than allowed, so new ones are merged into one overflow series; a warning, no points were lost. */
		METRIC_SERIES_OVERFLOW
	}
}
