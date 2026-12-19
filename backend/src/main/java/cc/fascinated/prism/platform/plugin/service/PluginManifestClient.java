package cc.fascinated.prism.platform.plugin.service;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.plugin.model.PluginManifest;
import cc.fascinated.prism.platform.plugin.model.PluginManifestEntry;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the plugin manifest from S3 on every request and checks it before anything is handed to a caller. The manifest
 * is never cached, so a new release shows up on the next request.
 */
@Component
public class PluginManifestClient {

	/** The manifest is a few hundred bytes per platform; anything past this is not a manifest. */
	private static final int MAX_MANIFEST_BYTES = 256 * 1024;
	private static final Set<String> PLATFORM_IDS = Set.of("paper", "velocity", "bungeecord");
	private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-fA-F]{64}");

	private final RestClient restClient;
	private final JsonMapper jsonMapper;

	public PluginManifestClient(RestClient restClient, JsonMapper jsonMapper) {
		this.restClient = restClient;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Downloads the manifest and returns it once every field has passed validation.
	 *
	 * @param manifestUrl absolute https URL of the manifest
	 * @return the validated manifest
	 * @throws ApiException {@code plugin_manifest_unavailable} (502) when S3 cannot be reached, answers with an error
	 *                      status, sends more than the size cap, or the body is not a valid manifest
	 */
	public PluginManifest fetch(String manifestUrl) {
		try {
			byte[] body = restClient.get()
				.uri(manifestUrl)
				.exchange((request, response) -> {
					if (!response.getStatusCode().is2xxSuccessful()) {
						throw new IOException("S3 answered " + response.getStatusCode().value());
					}
					try (InputStream stream = response.getBody()) {
						return readCapped(stream);
					}
				});
			PluginManifest manifest = jsonMapper.readValue(body, PluginManifest.class);
			validate(manifest);
			return manifest;
		} catch (RestClientException | JacksonException | IllegalArgumentException exception) {
			throw new ApiException(HttpStatus.BAD_GATEWAY, "plugin_manifest_unavailable",
				"The plugin manifest could not be loaded. Try again later.", exception);
		}
	}

	/**
	 * Reads a response body, failing once it exceeds the size cap so a huge object cannot exhaust memory.
	 *
	 * @param stream the response body
	 * @return the body bytes
	 * @throws IOException when the body is larger than {@link #MAX_MANIFEST_BYTES} or cannot be read
	 */
	private static byte[] readCapped(InputStream stream) throws IOException {
		byte[] bytes = stream.readNBytes(MAX_MANIFEST_BYTES + 1);
		if (bytes.length > MAX_MANIFEST_BYTES) {
			throw new IOException("manifest is larger than " + MAX_MANIFEST_BYTES + " bytes");
		}
		return bytes;
	}

	/**
	 * Checks the manifest's fields: the three known platforms and no others, a hex SHA-256, a positive size, a
	 * relative file path that stays inside the manifest's folder and a non-blank signature.
	 *
	 * @param manifest the parsed manifest
	 * @throws IllegalArgumentException when a field is missing or invalid
	 */
	private static void validate(PluginManifest manifest) {
		if (manifest.version() == null || manifest.version().isBlank()) {
			throw new IllegalArgumentException("version is blank");
		}
		if (manifest.releasedAt() == null) {
			throw new IllegalArgumentException("releasedAt is missing");
		}
		if (manifest.platforms() == null || !manifest.platforms().keySet().equals(PLATFORM_IDS)) {
			throw new IllegalArgumentException("platforms must be exactly " + PLATFORM_IDS);
		}
		for (Map.Entry<String, PluginManifestEntry> platform : manifest.platforms().entrySet()) {
			validateEntry(platform.getKey(), platform.getValue());
		}
	}

	/**
	 * Checks one platform's entry.
	 *
	 * @param platformId the platform key the entry sits under
	 * @param entry the entry to check
	 * @throws IllegalArgumentException when a field is missing or invalid
	 */
	private static void validateEntry(String platformId, PluginManifestEntry entry) {
		if (entry == null) {
			throw new IllegalArgumentException(platformId + " is missing");
		}
		if (!isSafeRelativePath(entry.file())) {
			throw new IllegalArgumentException(platformId + " has an unsafe file path");
		}
		if (entry.sha256() == null || !SHA256_PATTERN.matcher(entry.sha256()).matches()) {
			throw new IllegalArgumentException(platformId + " has an invalid sha256");
		}
		if (entry.size() <= 0) {
			throw new IllegalArgumentException(platformId + " has a non-positive size");
		}
		if (entry.signature() == null || entry.signature().isBlank()) {
			throw new IllegalArgumentException(platformId + " has no signature");
		}
	}

	/**
	 * Accepts only a relative path made of plain segments, so a file can never point outside the manifest's folder.
	 *
	 * @param file the path from the manifest
	 * @return {@code true} when the path is relative and has no empty, {@code .} or {@code ..} segment
	 */
	private static boolean isSafeRelativePath(String file) {
		if (file == null || file.isBlank() || file.startsWith("/") || file.contains("\\")) {
			return false;
		}
		return Arrays.stream(file.split("/", -1))
			.noneMatch((segment) -> segment.isEmpty() || segment.equals(".") || segment.equals(".."));
	}
}
