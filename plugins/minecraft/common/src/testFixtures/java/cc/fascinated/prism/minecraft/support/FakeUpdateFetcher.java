package cc.fascinated.prism.minecraft.support;

import cc.fascinated.prism.minecraft.update.UpdateFetcher;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Serves canned bodies by URL and writes downloads from the same map, so update checks run without a network.
 */
public final class FakeUpdateFetcher implements UpdateFetcher {

	private final Map<String, byte[]> bodies = new HashMap<>();
	private int downloadCount;

	/**
	 * Registers the body served for one URL.
	 *
	 * @return this fetcher, for chaining
	 */
	public FakeUpdateFetcher serve(String url, byte[] body) {
		bodies.put(url, body);
		return this;
	}

	/**
	 * @return how many downloads were started
	 */
	public int downloadCount() {
		return downloadCount;
	}

	@Override
	public Optional<byte[]> getBytes(URI uri, long maxBytes) {
		return Optional.ofNullable(bodies.get(uri.toString()));
	}

	@Override
	public void download(URI uri, Path target, long maxBytes) throws IOException {
		downloadCount++;
		Files.write(target, bodies.get(uri.toString()));
	}
}
