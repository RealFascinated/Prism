package cc.fascinated.prism.platform.plugin.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.plugin.config.PluginProperties;
import cc.fascinated.prism.platform.plugin.dto.PluginUpdateResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Hands out where the Minecraft plugin manifest and its signature are published, so pages and plugins can fetch the
 * current builds.
 */
@Service
public class PluginUpdateService {

	private static final String MANIFEST_FILE_NAME = "manifest.json";
	private static final String SIGNATURE_FILE_NAME = "manifest.json.sig";

	private final PluginProperties properties;

	public PluginUpdateService(PluginProperties properties) {
		this.properties = properties;
	}

	/**
	 * Builds the full URLs of the Minecraft plugin manifest and its signature from the configured S3 URL, bucket and path.
	 *
	 * @return the manifest and signature URLs
	 * @throws ApiException {@code plugin_updates_unavailable} (404) when no S3 URL is configured
	 */
	public PluginUpdateResponse minecraftUpdate() {
		if (properties.s3Url() == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, "plugin_updates_unavailable",
				"Plugin updates are not available on this server.");
		}
		String folderUrl = String.join("/", properties.s3Url(), properties.bucket(), properties.minecraft().path());
		return new PluginUpdateResponse(folderUrl + "/" + MANIFEST_FILE_NAME, folderUrl + "/" + SIGNATURE_FILE_NAME);
	}
}
