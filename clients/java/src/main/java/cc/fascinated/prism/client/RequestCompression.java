package cc.fascinated.prism.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.zip.GZIPOutputStream;

/** Compresses ingest request bodies that are large enough for gzip to pay off. */
final class RequestCompression {

	/** Bodies below this size go out plain: gzip would save little and the server still has to inflate them. */
	static final int MIN_COMPRESSED_BYTES = 1024;
	private static final int BUFFER_BYTES = 8192;

	/**
	 * Tells whether a body of the given size is sent compressed.
	 *
	 * @param bodyBytes size of the serialised body
	 * @return true when the body is at least {@link #MIN_COMPRESSED_BYTES}
	 */
	static boolean shouldCompress(int bodyBytes) {
		return bodyBytes >= MIN_COMPRESSED_BYTES;
	}

	/**
	 * Compresses a body with gzip. CPU-bound, so it runs on the delivery thread and never on a caller's thread.
	 *
	 * @param body the serialised body
	 * @return the gzip stream of the body
	 */
	static byte[] gzip(byte[] body) {
		ByteArrayOutputStream compressed = new ByteArrayOutputStream(body.length / 4 + 32);
		try (GZIPOutputStream gzip = new GZIPOutputStream(compressed, BUFFER_BYTES)) {
			gzip.write(body);
		} catch (IOException exception) {
			throw new UncheckedIOException("an in-memory body cannot be compressed", exception);
		}
		return compressed.toByteArray();
	}
}
