package cc.fascinated.prism.platform.monitoring.geo;

import java.io.IOException;
import java.io.InputStream;

/**
 * Where the GeoLite2 country archive and its published checksum come from. Tests replace the MaxMind implementation with a
 * local source.
 */
public interface GeoArchiveSource {

	/**
	 * Fetches the published SHA-256 of the current archive.
	 *
	 * @return the text the publisher sent, which starts with the 64-character lowercase hex digest
	 * @throws IOException when the publisher cannot be reached or refuses the credentials
	 */
	String fetchChecksum() throws IOException;

	/**
	 * Opens the current archive as a gzip-compressed tar.
	 *
	 * @return the archive bytes; the caller closes the stream
	 * @throws IOException when the publisher cannot be reached or refuses the credentials
	 */
	InputStream openArchive() throws IOException;
}
