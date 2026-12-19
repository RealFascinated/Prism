package cc.fascinated.prism.minecraft.update;

import java.time.Instant;
import java.util.Map;

/**
 * A signed release description. {@code platforms} is keyed by platform name, such as {@code paper}.
 */
public record UpdateManifest(String version, Instant releasedAt, Map<String, PlatformBuild> platforms) {

	/**
	 * One platform's jar. {@code file} is relative to the manifest URL.
	 */
	public record PlatformBuild(String file, String sha256, long size) {}
}
