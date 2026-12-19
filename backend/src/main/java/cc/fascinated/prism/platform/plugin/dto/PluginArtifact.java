package cc.fascinated.prism.platform.plugin.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One platform's jar as published in the manifest, with its absolute download URL.
 *
 * @param downloadUrl absolute URL of the jar
 * @param file path of the jar relative to the manifest's folder
 * @param sha256 lowercase or uppercase hex SHA-256 of the jar
 * @param size jar size in bytes
 * @param signature base64 Ed25519 signature of this platform's build
 */
public record PluginArtifact(
	String downloadUrl,
	String file,
	String sha256,
	long size,
	@Schema(description = "Base64 Ed25519 signature of this build. Verify it with the plugin's public key before trusting the jar.")
	String signature
) {
}
