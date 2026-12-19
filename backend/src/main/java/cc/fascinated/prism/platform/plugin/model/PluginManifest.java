package cc.fascinated.prism.platform.plugin.model;

import java.time.Instant;
import java.util.Map;

/**
 * The {@code manifest.json} published next to the plugin jars, as read from S3 before validation.
 *
 * @param version release version
 * @param releasedAt when the release was published
 * @param platforms each platform's build, keyed by platform id
 */
public record PluginManifest(String version, Instant releasedAt, Map<String, PluginManifestEntry> platforms) {
}
