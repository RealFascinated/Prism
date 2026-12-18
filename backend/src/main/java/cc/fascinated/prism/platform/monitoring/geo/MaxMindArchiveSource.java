package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.geo.GeoProperties;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import org.springframework.stereotype.Component;

/**
 * Downloads the GeoLite2 country edition from MaxMind. The credentials go in a Basic authorization header that is sent only
 * to MaxMind's download host. MaxMind answers the download with a redirect to its storage host, so https redirects to
 * other hosts are followed without the header, and the key never leaves the download host.
 */
@Component
public class MaxMindArchiveSource implements GeoArchiveSource {

	private static final String HOST = "download.maxmind.com";
	private static final String ARCHIVE_URI = "https://" + HOST + "/geoip/databases/GeoLite2-Country/download?suffix=tar.gz";
	private static final String CHECKSUM_URI = ARCHIVE_URI.replace("suffix=tar.gz", "suffix=tar.gz.sha256");
	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);
	private static final int MAX_REDIRECTS = 3;

	private final GeoProperties properties;
	private final HttpClient client = HttpClient.newBuilder()
		.connectTimeout(CONNECT_TIMEOUT)
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	public MaxMindArchiveSource(GeoProperties properties) {
		this.properties = properties;
	}

	@Override
	public String fetchChecksum() throws IOException {
		HttpResponse<InputStream> response = send(CHECKSUM_URI);
		try (InputStream body = response.body()) {
			return new String(body.readNBytes(256), StandardCharsets.US_ASCII);
		} catch (IOException exception) {
			throw unreachable();
		}
	}

	@Override
	public InputStream openArchive() throws IOException {
		return send(ARCHIVE_URI).body();
	}

	/**
	 * Sends a GET with the credentials. Transport failures and every error status are reported with fixed sentences, so
	 * neither the URL nor the response text can reach an administrator's status page.
	 */
	private HttpResponse<InputStream> send(String uri) throws IOException {
		String credentials = properties.accountId() + ":" + properties.licenseKey();
		String authorization = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
		URI target = URI.create(uri);
		try {
			for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
				HttpRequest.Builder builder = HttpRequest.newBuilder(target).timeout(REQUEST_TIMEOUT).GET();
				if (HOST.equals(target.getHost())) {
					builder.header("Authorization", authorization);
				}
				HttpRequest request = builder.build();
				HttpResponse<InputStream> response;
				try {
					response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
				} catch (IOException exception) {
					throw unreachable();
				}
				int status = response.statusCode();
				if (status == 200) {
					return response;
				}
				response.body().close();
				if (status == 401 || status == 403) {
					throw new GeoRefreshException("MaxMind rejected the account id or license key");
				}
				if (status >= 300 && status < 400) {
					target = redirectTarget(target, response.headers().firstValue("Location").orElse(null));
					continue;
				}
				throw new GeoRefreshException("MaxMind returned HTTP " + status);
			}
			throw new GeoRefreshException("MaxMind redirected too many times");
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new GeoRefreshException("The download was interrupted");
		}
	}

	private static GeoRefreshException unreachable() {
		return new GeoRefreshException("MaxMind could not be reached");
	}

	private static URI redirectTarget(URI current, String location) throws GeoRefreshException {
		if (location == null) {
			throw new GeoRefreshException("MaxMind sent a redirect without a location");
		}
		URI next = current.resolve(location);
		if (!"https".equals(next.getScheme()) || next.getHost() == null) {
			throw new GeoRefreshException("MaxMind redirected to an insecure address");
		}
		return next;
	}
}
