package cc.fascinated.prism.common.web;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * The address users reach the web app at, bound from {@code prism.public-base-url}. Emailed links are built from it.
 * Startup fails when it is missing or not an absolute http(s) URL.
 *
 * @param publicBaseUrl absolute URL of the web app; a trailing slash is dropped
 */
@ConfigurationProperties("prism")
public record PublicUrlProperties(String publicBaseUrl) {

	public PublicUrlProperties {
		if (publicBaseUrl == null || publicBaseUrl.isBlank()) {
			throw new IllegalArgumentException("prism.public-base-url must be set");
		}
		URI uri = URI.create(publicBaseUrl.strip());
		boolean httpScheme = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
		if (!httpScheme || uri.getHost() == null) {
			throw new IllegalArgumentException("prism.public-base-url must be an absolute http(s) URL");
		}
		publicBaseUrl = publicBaseUrl.strip().replaceAll("/+$", "");
	}

	/**
	 * Builds a link into the web app.
	 *
	 * @param path the page path, starting with {@code /}
	 * @param queryName the query parameter to add, or {@code null} for none
	 * @param queryValue the value of that parameter
	 * @return the absolute URL
	 */
	public String link(String path, String queryName, String queryValue) {
		UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(publicBaseUrl).path(path);
		if (queryName != null) {
			builder.queryParam(queryName, queryValue);
		}
		return builder.build().encode().toUriString();
	}
}
