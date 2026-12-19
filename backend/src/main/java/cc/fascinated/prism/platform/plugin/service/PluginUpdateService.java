package cc.fascinated.prism.platform.plugin.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.plugin.config.PluginProperties;
import cc.fascinated.prism.platform.plugin.dto.PluginManifestResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Hands out where the Minecraft plugin manifest is published, so pages can offer the current builds.
 */
@Service
public class PluginUpdateService {

	private final PluginProperties properties;

	public PluginUpdateService(PluginProperties properties) {
		this.properties = properties;
	}

	/**
	 * Returns the configured manifest URL.
	 *
	 * @return the manifest location
	 * @throws ApiException {@code plugin_updates_unavailable} (404) when no manifest URL is configured
	 */
	public PluginManifestResponse manifestUrl() {
		if (properties.manifestUrl() == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, "plugin_updates_unavailable",
				"Plugin updates are not available on this server.");
		}
		return new PluginManifestResponse(properties.manifestUrl());
	}
}
