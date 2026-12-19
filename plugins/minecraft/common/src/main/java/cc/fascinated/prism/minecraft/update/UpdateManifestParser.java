package cc.fascinated.prism.minecraft.update;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses an update manifest and checks its shape. The signature must be verified before this runs, since the parser
 * trusts the content it reads.
 */
public final class UpdateManifestParser {

	private static final JsonMapper MAPPER = JsonMapper.builder()
		.addModule(new JavaTimeModule())
		.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
		.build();
	private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("[0-9a-fA-F]{64}");

	/**
	 * Parses and validates a manifest.
	 *
	 * @param manifestBytes the manifest exactly as it was signed
	 * @return the parsed manifest, with every platform build validated
	 * @throws IllegalArgumentException when the JSON is malformed, a field is missing, or a value is out of shape
	 */
	public static UpdateManifest parse(byte[] manifestBytes) {
		UpdateManifest manifest;
		try {
			manifest = MAPPER.readValue(manifestBytes, UpdateManifest.class);
		} catch (IOException exception) {
			throw new IllegalArgumentException("manifest is not valid JSON: " + exception.getMessage(), exception);
		}
		if (!VersionComparator.isValid(manifest.version())) {
			throw new IllegalArgumentException("manifest version is not a dotted version: " + manifest.version());
		}
		for (Map.Entry<String, UpdateManifest.PlatformBuild> platformEntry : manifest.platforms().entrySet()) {
			validateBuild(platformEntry.getKey(), platformEntry.getValue());
		}
		return manifest;
	}

	/**
	 * Rejects a platform entry whose file, checksum or size cannot be used.
	 */
	private static void validateBuild(String platform, UpdateManifest.PlatformBuild build) {
		if (build.file() == null || build.file().isBlank()) {
			throw new IllegalArgumentException("manifest has no file for " + platform);
		}
		if (build.sha256() == null || !SHA256_HEX_PATTERN.matcher(build.sha256()).matches()) {
			throw new IllegalArgumentException("manifest sha256 for " + platform + " is not 64 hex characters");
		}
		if (build.size() < 0) {
			throw new IllegalArgumentException("manifest size for " + platform + " is negative");
		}
	}
}
