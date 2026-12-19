package cc.fascinated.prism.platform.plugin.model;

/**
 * One platform's entry in the manifest.
 *
 * @param file jar path relative to the manifest's folder
 * @param sha256 hex SHA-256 of the jar
 * @param size jar size in bytes
 * @param signature base64 Ed25519 signature of the platform's build
 */
public record PluginManifestEntry(String file, String sha256, long size, String signature) {
}
