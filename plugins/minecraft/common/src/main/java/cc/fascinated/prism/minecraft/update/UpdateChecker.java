package cc.fascinated.prism.minecraft.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Runs one update check. The backend names the signed manifest, the manifest's signature is verified before anything in it
 * is trusted, and this platform's jar is downloaded into a staging directory. A jar is only returned once its size and
 * SHA-256 match the signed manifest, so the caller can apply it without checking again.
 */
public final class UpdateChecker {

	private static final long MAX_METADATA_BYTES = 256L * 1024;
	private static final long MAX_JAR_BYTES = 64L * 1024 * 1024;
	private static final String MANIFEST_URL_FIELD = "manifestUrl";
	private static final String SIGNATURE_URL_FIELD = "signatureUrl";
	private static final String STAGED_FILE_PREFIX = "prism-update-";
	private static final String STAGED_FILE_SUFFIX = ".jar";
	private static final String SHA256_ALGORITHM = "SHA-256";

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private final UpdateFetcher fetcher;
	private final SignatureVerifier signatureVerifier;
	private final URI backendUpdateUrl;
	private final Path stagingDirectory;

	/**
	 * @param stagingDirectory existing directory where verified jars are written until the caller applies them
	 */
	public UpdateChecker(UpdateFetcher fetcher, SignatureVerifier signatureVerifier, URI backendUpdateUrl, Path stagingDirectory) {
		this.fetcher = fetcher;
		this.signatureVerifier = signatureVerifier;
		this.backendUpdateUrl = backendUpdateUrl;
		this.stagingDirectory = stagingDirectory;
	}

	/**
	 * Checks for a newer build for one platform. Remote failures come back as {@link UpdateCheckResult.Unavailable} or
	 * {@link UpdateCheckResult.Rejected} and never as exceptions.
	 *
	 * @param currentVersion the version the plugin is running
	 * @param platform the platform key in the manifest, such as {@code paper}
	 * @return the outcome of the check
	 */
	public UpdateCheckResult check(String currentVersion, String platform) {
		try {
			return checkOrFail(currentVersion, platform);
		} catch (IOException | IllegalArgumentException exception) {
			return new UpdateCheckResult.Unavailable("update check failed: " + exception.getMessage());
		}
	}

	private UpdateCheckResult checkOrFail(String currentVersion, String platform) throws IOException {
		Optional<byte[]> backendResponse = fetcher.getBytes(backendUpdateUrl, MAX_METADATA_BYTES);
		if (backendResponse.isEmpty()) {
			return new UpdateCheckResult.Unavailable("update endpoint is not published");
		}
		BackendUpdateUrls updateUrls = readBackendUpdateUrls(backendResponse.get());
		URI manifestUri = updateUrls.manifestUri();
		URI signatureUri = updateUrls.signatureUri();
		if (!UpdateUrls.isHttps(manifestUri) || !UpdateUrls.isHttps(signatureUri)) {
			return new UpdateCheckResult.Rejected("manifest and signature URLs must use https");
		}
		if (!UpdateUrls.isSameHost(manifestUri, signatureUri)) {
			return new UpdateCheckResult.Rejected("signature URL is not on the manifest's host");
		}

		Optional<byte[]> manifestBytes = fetcher.getBytes(manifestUri, MAX_METADATA_BYTES);
		if (manifestBytes.isEmpty()) {
			return new UpdateCheckResult.Unavailable("manifest is not published");
		}
		Optional<byte[]> signatureBytes = fetcher.getBytes(signatureUri, MAX_METADATA_BYTES);
		if (signatureBytes.isEmpty()) {
			return new UpdateCheckResult.Rejected("manifest has no signature");
		}
		String signature = new String(signatureBytes.get(), StandardCharsets.US_ASCII);
		if (!signatureVerifier.verify(manifestBytes.get(), signature)) {
			return new UpdateCheckResult.Rejected("manifest signature is invalid");
		}

		UpdateManifest manifest;
		try {
			manifest = UpdateManifestParser.parse(manifestBytes.get());
		} catch (IllegalArgumentException exception) {
			return new UpdateCheckResult.Rejected("manifest is malformed: " + exception.getMessage());
		}
		UpdateManifest.PlatformBuild build = manifest.platforms().get(platform);
		if (build == null) {
			return new UpdateCheckResult.Unavailable("no build is published for " + platform);
		}
		if (!VersionComparator.isNewer(currentVersion, manifest.version())) {
			return new UpdateCheckResult.UpToDate(currentVersion);
		}

		URI jarUri = manifestUri.resolve(build.file());
		if (!UpdateUrls.isHttps(jarUri) || !UpdateUrls.isSameHost(manifestUri, jarUri)) {
			return new UpdateCheckResult.Rejected("jar URL must use https on the manifest's host");
		}
		if (build.size() > MAX_JAR_BYTES) {
			return new UpdateCheckResult.Rejected("jar is larger than the update size limit");
		}
		return stageJar(jarUri, build, manifest.version());
	}

	/**
	 * Downloads the jar and keeps it only if it matches the manifest. The staged file is deleted on every failure path.
	 */
	private UpdateCheckResult stageJar(URI jarUri, UpdateManifest.PlatformBuild build, String version) throws IOException {
		Path stagedJar = Files.createTempFile(stagingDirectory, STAGED_FILE_PREFIX, STAGED_FILE_SUFFIX);
		boolean staged = false;
		try {
			fetcher.download(jarUri, stagedJar, MAX_JAR_BYTES);
			if (Files.size(stagedJar) != build.size() || !sha256Hex(stagedJar).equalsIgnoreCase(build.sha256())) {
				return new UpdateCheckResult.Rejected("downloaded jar does not match the signed manifest");
			}
			staged = true;
			return new UpdateCheckResult.StagedReady(version, stagedJar);
		} finally {
			if (!staged) {
				Files.deleteIfExists(stagedJar);
			}
		}
	}

	/**
	 * Reads the manifest and signature URLs from the backend's JSON response.
	 *
	 * @throws IOException when the body is not JSON or either URL field is missing or not text
	 */
	private static BackendUpdateUrls readBackendUpdateUrls(byte[] backendResponse) throws IOException {
		JsonNode responseNode = MAPPER.readTree(backendResponse);
		return new BackendUpdateUrls(readUrlField(responseNode, MANIFEST_URL_FIELD), readUrlField(responseNode, SIGNATURE_URL_FIELD));
	}

	private static URI readUrlField(JsonNode responseNode, String fieldName) throws IOException {
		JsonNode fieldNode = responseNode.get(fieldName);
		if (fieldNode == null || !fieldNode.isTextual()) {
			throw new IOException("update endpoint returned no " + fieldName);
		}
		return URI.create(fieldNode.asText());
	}

	/**
	 * The two URLs the backend names for one update: the signed manifest and its detached signature.
	 */
	private record BackendUpdateUrls(URI manifestUri, URI signatureUri) {
	}

	private static String sha256Hex(Path file) throws IOException {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance(SHA256_ALGORITHM);
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(SHA256_ALGORITHM + " is not available", exception);
		}
		try (InputStream input = new DigestInputStream(Files.newInputStream(file), digest)) {
			input.transferTo(OutputStream.nullOutputStream());
		}
		return HexFormat.of().formatHex(digest.digest());
	}
}
