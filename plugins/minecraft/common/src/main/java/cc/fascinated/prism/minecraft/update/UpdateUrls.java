package cc.fascinated.prism.minecraft.update;

import java.net.URI;

/**
 * URL rules shared by the fetcher and the checker. The backend call may use http or https, because a self-hosted Prism
 * may not have TLS. The manifest, its signature and the jar must use https and stay on the manifest's host, so the
 * signed artifacts never travel in clear text.
 */
public final class UpdateUrls {

	private static final String HTTPS_SCHEME = "https";
	private static final String HTTP_SCHEME = "http";
	private static final String BACKEND_UPDATE_PATH = "/v1/plugins/minecraft/update";

	/**
	 * Builds the backend endpoint that names the signed manifest for the running Prism.
	 *
	 * @param prismApiUrl the configured Prism API address without a trailing slash, such as {@code https://prism.example/api}
	 * @return the update endpoint under that address
	 */
	public static URI backendUpdateUri(String prismApiUrl) {
		return URI.create(prismApiUrl + BACKEND_UPDATE_PATH);
	}

	/**
	 * Tells whether the URI uses https.
	 */
	public static boolean isHttps(URI uri) {
		return HTTPS_SCHEME.equalsIgnoreCase(uri.getScheme());
	}

	/**
	 * Tells whether the URI uses http or https.
	 */
	public static boolean isHttpOrHttps(URI uri) {
		return isHttps(uri) || HTTP_SCHEME.equalsIgnoreCase(uri.getScheme());
	}

	/**
	 * Tells whether both URIs name the same host, ignoring case.
	 */
	public static boolean isSameHost(URI first, URI second) {
		String firstHost = first.getHost();
		return firstHost != null && firstHost.equalsIgnoreCase(second.getHost());
	}
}
