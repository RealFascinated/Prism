package cc.fascinated.prism.client.lifecycle;

/**
 * Active time measured over one span of a player's session, sent as {@code window_ms} and {@code active_ms}.
 *
 * @param windowMillis the length of the span, 0 to 300000
 * @param activeMillis the part of the span the actor was active, 0 up to {@code windowMillis}
 */
public record ActivityWindow(long windowMillis, long activeMillis) {

	/** The longest span one window may describe; longer spans are split. */
	public static final long MAX_WINDOW_MILLIS = 300_000L;

	/**
	 * Checks both lengths.
	 *
	 * @throws IllegalArgumentException when the window is outside 0 to 300000 ms or the active time is outside 0 to the window
	 */
	public ActivityWindow {
		if (windowMillis < 0 || windowMillis > MAX_WINDOW_MILLIS) {
			throw new IllegalArgumentException("window must be between 0 and " + MAX_WINDOW_MILLIS + " milliseconds");
		}
		if (activeMillis < 0 || activeMillis > windowMillis) {
			throw new IllegalArgumentException("active time must be between 0 and the window length");
		}
	}
}
