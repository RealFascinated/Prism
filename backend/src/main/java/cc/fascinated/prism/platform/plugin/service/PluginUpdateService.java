package cc.fascinated.prism.platform.plugin.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.plugin.config.PluginProperties;
import cc.fascinated.prism.platform.plugin.dto.PluginArtifact;
import cc.fascinated.prism.platform.plugin.dto.PluginPlatforms;
import cc.fascinated.prism.platform.plugin.dto.PluginUpdateResponse;
import cc.fascinated.prism.platform.plugin.model.PluginManifest;
import cc.fascinated.prism.platform.plugin.model.PluginManifestEntry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Serves the current Minecraft plugin builds. Each request reads the signed manifest from S3 and answers with its
 * contents plus an absolute download URL per platform, so callers need only this one request.
 */
@Service
public class PluginUpdateService {

	private static final String MANIFEST_FILE_NAME = "manifest.json";

	private final PluginProperties properties;
	private final PluginManifestClient manifestClient;

	public PluginUpdateService(PluginProperties properties, PluginManifestClient manifestClient) {
		this.properties = properties;
		this.manifestClient = manifestClient;
	}

	/**
	 * Fetches the manifest and builds the update response, resolving each jar's path against the manifest's folder.
	 *
	 * @return the version, release time and per-platform builds
	 * @throws ApiException {@code plugin_updates_unavailable} (404) when no S3 URL is configured, or
	 *                      {@code plugin_manifest_unavailable} (502) when the manifest cannot be loaded
	 */
	public PluginUpdateResponse minecraftUpdate() {
		if (properties.s3Url() == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, "plugin_updates_unavailable",
				"Plugin updates are not available on this server.");
		}
		String folderUrl = String.join("/", properties.s3Url(), properties.bucket(), properties.minecraft().path());
		PluginManifest manifest = manifestClient.fetch(folderUrl + "/" + MANIFEST_FILE_NAME);
		return new PluginUpdateResponse(manifest.version(), manifest.releasedAt(), new PluginPlatforms(
			artifact(manifest, "paper", folderUrl),
			artifact(manifest, "velocity", folderUrl),
			artifact(manifest, "bungeecord", folderUrl)
		));
	}

	/**
	 * Builds one platform's artifact from its validated manifest entry.
	 *
	 * @param manifest the validated manifest, which has an entry for every platform
	 * @param platformId the platform key to read
	 * @param folderUrl absolute URL of the folder holding the manifest and the jars
	 * @return the artifact with its download URL
	 */
	private static PluginArtifact artifact(PluginManifest manifest, String platformId, String folderUrl) {
		PluginManifestEntry entry = manifest.platforms().get(platformId);
		return new PluginArtifact(folderUrl + "/" + entry.file(), entry.file(), entry.sha256(), entry.size(),
			entry.signature());
	}
}
