package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import java.time.Instant;

/**
 * The accepted window of a skew-corrected timestamp, shared by the event and metric validators so both reject at the
 * same distance from the receive time.
 */
public final class TimestampWindows {

	/**
	 * Whether a skew-corrected timestamp is outside the window the ingest limits accept, which is
	 * {@code maxTimestampAge} in the past and {@code maxTimestampFutureOffset} in the future of the receive time.
	 *
	 * @param timestamp  the timestamp after the client skew was corrected
	 * @param receivedAt server time the request was received
	 * @param properties the ingest limits holding both ends of the window
	 * @return whether the timestamp is more than the allowed age in the past or offset in the future
	 */
	public static boolean isOutside(Instant timestamp, Instant receivedAt, IngestProperties properties) {
		return timestamp.isBefore(receivedAt.minus(properties.maxTimestampAge()))
			|| timestamp.isAfter(receivedAt.plus(properties.maxTimestampFutureOffset()));
	}
}
