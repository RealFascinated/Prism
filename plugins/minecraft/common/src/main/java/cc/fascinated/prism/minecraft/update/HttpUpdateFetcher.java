package cc.fascinated.prism.minecraft.update;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * JDK {@link HttpClient} implementation of {@link UpdateFetcher}. Redirects are followed by hand so each hop can be
 * checked: a hop must stay on the original host and may not turn an https request into http, so a redirect cannot move
 * the update elsewhere or strip its transport security. The checker enforces https for the artifacts themselves.
 */
public final class HttpUpdateFetcher implements UpdateFetcher {

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
	private static final int MAX_REDIRECTS = 5;
	private static final int HTTP_NOT_FOUND = 404;
	private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
	private static final int COPY_BUFFER_BYTES = 8192;

	private final HttpClient httpClient = HttpClient.newBuilder()
		.connectTimeout(CONNECT_TIMEOUT)
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	@Override
	public Optional<byte[]> getBytes(URI uri, long maxBytes) throws IOException {
		HttpResponse<InputStream> response = sendFollowingRedirects(uri);
		try (InputStream body = response.body()) {
			if (response.statusCode() == HTTP_NOT_FOUND) {
				return Optional.empty();
			}
			requireSuccess(response, uri);
			ByteArrayOutputStream bytes = new ByteArrayOutputStream();
			copyWithinLimit(body, bytes, maxBytes);
			return Optional.of(bytes.toByteArray());
		}
	}

	@Override
	public void download(URI uri, Path target, long maxBytes) throws IOException {
		HttpResponse<InputStream> response = sendFollowingRedirects(uri);
		try (InputStream body = response.body(); OutputStream output = Files.newOutputStream(target)) {
			requireSuccess(response, uri);
			copyWithinLimit(body, output, maxBytes);
		}
	}

	/**
	 * Sends a GET and follows redirects itself, rejecting any hop that leaves https or the original host.
	 *
	 * @return the final response, not yet checked for status
	 */
	private HttpResponse<InputStream> sendFollowingRedirects(URI originalUri) throws IOException {
		requireHttpOrHttps(originalUri);
		URI currentUri = originalUri;
		int redirectCount = 0;
		while (true) {
			HttpResponse<InputStream> response = send(currentUri);
			if (!REDIRECT_STATUSES.contains(response.statusCode())) {
				return response;
			}
			response.body().close();
			redirectCount++;
			if (redirectCount > MAX_REDIRECTS) {
				throw new IOException("update request redirected more than " + MAX_REDIRECTS + " times");
			}
			String location = response.headers().firstValue("Location")
				.orElseThrow(() -> new IOException("update redirect has no Location header"));
			URI redirectUri = currentUri.resolve(location);
			boolean downgradesToHttp = UpdateUrls.isHttps(originalUri) && !UpdateUrls.isHttps(redirectUri);
			if (downgradesToHttp || !UpdateUrls.isSameHost(originalUri, redirectUri)) {
				throw new IOException("update redirect left the original host or downgraded to http");
			}
			currentUri = redirectUri;
		}
	}

	private HttpResponse<InputStream> send(URI uri) throws IOException {
		HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
		try {
			return httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("update request was interrupted");
		}
	}

	private static void requireHttpOrHttps(URI uri) throws IOException {
		if (!UpdateUrls.isHttpOrHttps(uri)) {
			throw new IOException("update URLs must use http or https");
		}
	}

	private static void requireSuccess(HttpResponse<InputStream> response, URI uri) throws IOException {
		int statusCode = response.statusCode();
		if (statusCode / 100 != 2) {
			throw new IOException("HTTP " + statusCode + " from " + uri.getHost());
		}
	}

	/**
	 * Copies the stream, failing as soon as more than {@code maxBytes} arrive so an oversized response never fills memory or disk.
	 */
	private static void copyWithinLimit(InputStream source, OutputStream destination, long maxBytes) throws IOException {
		byte[] buffer = new byte[COPY_BUFFER_BYTES];
		long totalBytes = 0;
		int bytesRead;
		while ((bytesRead = source.read(buffer)) != -1) {
			totalBytes += bytesRead;
			if (totalBytes > maxBytes) {
				throw new IOException("update response is larger than " + maxBytes + " bytes");
			}
			destination.write(buffer, 0, bytesRead);
		}
	}
}
