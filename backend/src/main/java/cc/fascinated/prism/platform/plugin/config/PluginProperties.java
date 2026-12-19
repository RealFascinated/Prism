package cc.fascinated.prism.platform.plugin.config;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Plugin distribution settings, bound from {@code prism.plugins}. The manifest URL has no default: it points at wherever
 * the plugin builds are published, which differs per deployment. Startup fails when it is set but is not an absolute
 * https URL, so a broken address never reaches the download buttons.
 *
 * @param manifestUrl absolute https URL of the Minecraft plugin manifest, or {@code null} when not configured
 */
@ConfigurationProperties("prism.plugins")
public record PluginProperties(String manifestUrl) {

	public PluginProperties {
		manifestUrl = manifestUrl == null || manifestUrl.isBlank() ? null : manifestUrl.strip();
		if (manifestUrl != null && !isAbsoluteHttps(manifestUrl)) {
			throw new IllegalArgumentException("prism.plugins.manifest-url must be an absolute https URL");
		}
	}

	/**
	 * Whether a value is an absolute https URL with a host.
	 *
	 * @param value the candidate URL
	 * @return {@code true} when the value parses as an absolute https URL with a host
	 */
	private static boolean isAbsoluteHttps(String value) {
		try {
			URI uri = URI.create(value);
			return "https".equals(uri.getScheme()) && uri.getHost() != null;
		} catch (IllegalArgumentException exception) {
			return false;
		}
	}
}
