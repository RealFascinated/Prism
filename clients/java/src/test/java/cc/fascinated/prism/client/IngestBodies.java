package cc.fascinated.prism.client;

import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.zip.GZIPInputStream;

/** Reads the ingest request bodies the test servers receive, inflating them when the client sent gzip. */
final class IngestBodies {

	/**
	 * Returns the body the client sent, undoing gzip so tests can assert on the JSON.
	 *
	 * @param exchange the request being served
	 * @param wireBody the body bytes as they arrived
	 * @return the JSON bytes of the body, inflated when {@code Content-Encoding} is gzip
	 */
	static byte[] inflate(HttpExchange exchange, byte[] wireBody) throws IOException {
		if (!"gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
			return wireBody;
		}
		try (GZIPInputStream inflated = new GZIPInputStream(new ByteArrayInputStream(wireBody))) {
			return inflated.readAllBytes();
		}
	}
}
