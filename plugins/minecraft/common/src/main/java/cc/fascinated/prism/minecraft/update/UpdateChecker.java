package cc.fascinated.prism.minecraft.update;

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
 * Runs one update check. The backend returns the release for every platform; this platform's entry is verified against
 * its Ed25519 signature before anything in it is trusted, and the jar is downloaded into a staging directory. A jar is only
 * returned once its size and SHA-256 match the signed values, so the caller can apply it without checking again.
 */
public final class UpdateChecker {

	private static final long MAX_RELEASE_BYTES = 256L * 1024;
	private static final long MAX_JAR_BYTES = 64L * 1024 * 1024;
	private static final String STAGED_FILE_PREFIX = "prism-update-";
	private static final String STAGED_FILE_SUFFIX = ".jar";
	private static final String SHA256_ALGORITHM = "SHA-256";

	/**
	 * Names the signed message format. A signature made for any other message kind cannot pass as a release signature.
	 */
	private static final String SIGNED_MESSAGE_TAG = "prism-plugin-v1";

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
	 * Checks for a newer build for one platform. Remote failures come back as {@link UpdateCheckResult.Failed},
	 * {@link UpdateCheckResult.Unavailable} or {@link UpdateCheckResult.Rejected} and never as exceptions.
	 *
	 * @param currentVersion the version the plugin is running
	 * @param platform the platform key in the release, such as {@code paper}
	 * @return the outcome of the check
	 */
	public UpdateCheckResult check(String currentVersion, String platform) {
		try {
			return checkOrFail(currentVersion, platform);
		} catch (IOException | IllegalArgumentException exception) {
			return new UpdateCheckResult.Failed(exception.getMessage());
		}
	}

	private UpdateCheckResult checkOrFail(String currentVersion, String platform) throws IOException {
		Optional<byte[]> releaseBytes = fetcher.getBytes(backendUpdateUrl, MAX_RELEASE_BYTES);
		if (releaseBytes.isEmpty()) {
			return new UpdateCheckResult.Unavailable("update endpoint is not published");
		}
		UpdateRelease release;
		try {
			release = UpdateReleaseParser.parse(releaseBytes.get());
		} catch (IllegalArgumentException exception) {
			return new UpdateCheckResult.Rejected("update is malformed: " + exception.getMessage());
		}
		UpdateRelease.PlatformBuild build = release.platforms().get(platform);
		if (build == null) {
			return new UpdateCheckResult.Unavailable("no build is published for " + platform);
		}
		String signedMessage = signedMessage(platform, release.version(), build);
		if (!signatureVerifier.verify(signedMessage, build.signature())) {
			return new UpdateCheckResult.Rejected("update signature is invalid");
		}
		if (!VersionComparator.isNewer(currentVersion, release.version())) {
			return new UpdateCheckResult.UpToDate(currentVersion);
		}
		if (!isHttpsDownloadOfFile(build.downloadUri(), build.file())) {
			return new UpdateCheckResult.Rejected("download URL must use https and end with the signed file name");
		}
		if (build.size() > MAX_JAR_BYTES) {
			return new UpdateCheckResult.Rejected("jar is larger than the update size limit");
		}
		return stageJar(build, release.version());
	}

	/**
	 * Builds the exact text the backend signed: the tag, then the platform, version, file, SHA-256 and size, one per line
	 * with no trailing newline.
	 */
	private static String signedMessage(String platform, String version, UpdateRelease.PlatformBuild build) {
		return String.join("\n", SIGNED_MESSAGE_TAG, platform, version, build.file(), build.sha256(), Long.toString(build.size()));
	}

	/**
	 * Tells whether the download uses https and its path ends with the signed file name, so the file served is the one signed.
	 */
	private static boolean isHttpsDownloadOfFile(URI downloadUri, String file) {
		String path = downloadUri.getPath();
		return UpdateUrls.isHttps(downloadUri) && path != null && path.endsWith("/" + file);
	}

	/**
	 * Downloads the jar and keeps it only if it matches the signed size and SHA-256. The staged file is deleted on every failure path.
	 */
	private UpdateCheckResult stageJar(UpdateRelease.PlatformBuild build, String version) throws IOException {
		Path stagedJar = Files.createTempFile(stagingDirectory, STAGED_FILE_PREFIX, STAGED_FILE_SUFFIX);
		boolean staged = false;
		try {
			fetcher.download(build.downloadUri(), stagedJar, MAX_JAR_BYTES);
			if (Files.size(stagedJar) != build.size() || !sha256Hex(stagedJar).equalsIgnoreCase(build.sha256())) {
				return new UpdateCheckResult.Rejected("downloaded jar does not match the signed release");
			}
			staged = true;
			return new UpdateCheckResult.StagedReady(version, stagedJar);
		} finally {
			if (!staged) {
				Files.deleteIfExists(stagedJar);
			}
		}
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
