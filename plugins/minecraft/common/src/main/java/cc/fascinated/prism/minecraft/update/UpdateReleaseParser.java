package cc.fascinated.prism.minecraft.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Parses the backend's update response and checks its shape. Fields the parser does not know are ignored so the backend
 * can add data without breaking older plugins. Nothing read here is trusted until the signature has been verified.
 */
public final class UpdateReleaseParser {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("[0-9a-fA-F]{64}");

	/**
	 * Parses and validates a release.
	 *
	 * @param releaseBytes the response body exactly as it was received
	 * @return the parsed release, with every platform entry validated
	 * @throws IllegalArgumentException when the JSON is malformed, a field is missing, or a value is out of shape
	 */
	public static UpdateRelease parse(byte[] releaseBytes) {
		JsonNode root;
		try {
			root = MAPPER.readTree(releaseBytes);
		} catch (IOException exception) {
			throw new IllegalArgumentException("update is not valid JSON: " + exception.getMessage(), exception);
		}
		if (root == null || !root.isObject()) {
			throw new IllegalArgumentException("update is not a JSON object");
		}
		String version = requireText(root, "version", "update");
		if (!VersionComparator.isValid(version)) {
			throw new IllegalArgumentException("update version is not a dotted version: " + version);
		}
		JsonNode platformsNode = root.get("platforms");
		if (platformsNode == null || !platformsNode.isObject()) {
			throw new IllegalArgumentException("update has no platforms object");
		}
		Map<String, UpdateRelease.PlatformBuild> platforms = new LinkedHashMap<>();
		platformsNode.properties().forEach((platformEntry) ->
			platforms.put(platformEntry.getKey(), parseBuild(platformEntry.getKey(), platformEntry.getValue())));
		return new UpdateRelease(version, Map.copyOf(platforms));
	}

	/**
	 * Reads one platform entry and rejects any field that cannot be used to download or verify the jar.
	 */
	private static UpdateRelease.PlatformBuild parseBuild(String platform, JsonNode buildNode) {
		if (!buildNode.isObject()) {
			throw new IllegalArgumentException("update entry for " + platform + " is not an object");
		}
		String context = "update entry for " + platform;
		URI downloadUri;
		try {
			downloadUri = URI.create(requireText(buildNode, "downloadUrl", context));
		} catch (IllegalArgumentException exception) {
			throw new IllegalArgumentException(context + " has an invalid downloadUrl", exception);
		}
		String file = requireText(buildNode, "file", context);
		String sha256 = requireText(buildNode, "sha256", context);
		if (!SHA256_HEX_PATTERN.matcher(sha256).matches()) {
			throw new IllegalArgumentException(context + " sha256 is not 64 hex characters");
		}
		JsonNode sizeNode = buildNode.get("size");
		if (sizeNode == null || !sizeNode.isIntegralNumber() || !sizeNode.canConvertToLong() || sizeNode.longValue() < 0) {
			throw new IllegalArgumentException(context + " has no valid size");
		}
		String signature = requireText(buildNode, "signature", context);
		return new UpdateRelease.PlatformBuild(downloadUri, file, sha256, sizeNode.longValue(), signature);
	}

	/**
	 * Returns a required non-blank text field.
	 */
	private static String requireText(JsonNode parentNode, String fieldName, String context) {
		JsonNode fieldNode = parentNode.get(fieldName);
		if (fieldNode == null || !fieldNode.isTextual() || fieldNode.asText().isBlank()) {
			throw new IllegalArgumentException(context + " has no " + fieldName);
		}
		return fieldNode.asText();
	}
}
