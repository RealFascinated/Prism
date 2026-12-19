package cc.fascinated.prism.minecraft.update;

import java.net.URI;
import java.util.Map;

/**
 * The backend's answer to an update check. {@code platforms} is keyed by platform name, such as {@code paper}. Every value
 * here is untrusted until the platform's signature has been verified.
 */
public record UpdateRelease(String version, Map<String, PlatformBuild> platforms) {

	/**
	 * One platform's jar. {@code file} is the signed file name, which the download URL must end with.
	 */
	public record PlatformBuild(URI downloadUri, String file, String sha256, long size, String signature) {}
}
