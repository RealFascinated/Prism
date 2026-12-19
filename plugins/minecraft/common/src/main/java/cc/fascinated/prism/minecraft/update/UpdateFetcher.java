package cc.fascinated.prism.minecraft.update;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Network access for the updater, kept behind an interface so the checker can run against a fake in tests.
 * Implementations refuse any response larger than {@code maxBytes}. A failed download may leave a partial file at the
 * target, so callers delete it.
 */
public interface UpdateFetcher {

	/**
	 * Reads a small resource into memory.
	 *
	 * @return the response body, or empty when the server answers 404
	 */
	Optional<byte[]> getBytes(URI uri, long maxBytes) throws IOException;

	/**
	 * Streams a resource into {@code target}, replacing whatever it contained.
	 */
	void download(URI uri, Path target, long maxBytes) throws IOException;
}
