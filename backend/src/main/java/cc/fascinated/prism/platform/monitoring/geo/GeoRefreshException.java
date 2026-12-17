package cc.fascinated.prism.platform.monitoring.geo;

import java.io.IOException;

/**
 * A geography refresh failure. Its message is safe to show administrators: it names the problem and never the URL, the
 * license key or the text of a response.
 */
final class GeoRefreshException extends IOException {

	private static final long serialVersionUID = 1L;

	/**
	 * Creates a failure with a message that is safe to show.
	 *
	 * @param message the sanitized reason
	 */
	GeoRefreshException(String message) {
		super(message);
	}
}
