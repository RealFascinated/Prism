package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.sign;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import cc.fascinated.prism.minecraft.support.FakeUpdateFetcher;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class UpdateCheckerTest {

	private static final String BACKEND_URL = "https://backend.example/api/plugin/update";
	private static final String MANIFEST_URL = "https://updates.example/prism/manifest.json";
	private static final String SIGNATURE_URL = "https://updates.example/prism/manifest.json.sig";
	private static final String JAR_FILE = "paper/prism-paper-1.2.0.jar";
	private static final String JAR_URL = "https://updates.example/prism/paper/prism-paper-1.2.0.jar";
	private static final byte[] JAR_BYTES = "verified jar contents".getBytes(StandardCharsets.UTF_8);
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();
	private static final KeyPair FOREIGN_KEYS = generateKeyPair();

	@TempDir
	Path stagingDirectory;

	@Test
	void testStagesVerifiedJarForNewerVersion() throws IOException {
		byte[] manifest = manifestJson("1.2.0", sha256Hex(JAR_BYTES), JAR_BYTES.length).getBytes(StandardCharsets.UTF_8);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, backendJson())
			.serve(MANIFEST_URL, manifest)
			.serve(SIGNATURE_URL, sign(TRUSTED_KEYS.getPrivate(), manifest).getBytes(StandardCharsets.US_ASCII))
			.serve(JAR_URL, JAR_BYTES);

		UpdateCheckResult.StagedReady staged = assertInstanceOf(UpdateCheckResult.StagedReady.class, checker(fetcher).check("1.1.0", "paper"));

		assertEquals("1.2.0", staged.version());
		assertArrayEquals(JAR_BYTES, Files.readAllBytes(staged.stagedJar()));
	}

	@Test
	void testRejectsSignatureOnAnotherHostAndDownloadsNothing() throws IOException {
		byte[] manifest = manifestJson("1.2.0", sha256Hex(JAR_BYTES), JAR_BYTES.length).getBytes(StandardCharsets.UTF_8);
		String foreignSignatureUrl = "https://evil.example/prism/manifest.json.sig";
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, backendJson(foreignSignatureUrl))
			.serve(MANIFEST_URL, manifest)
			.serve(foreignSignatureUrl, sign(TRUSTED_KEYS.getPrivate(), manifest).getBytes(StandardCharsets.US_ASCII))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(0, fetcher.downloadCount());
	}

	@Test
	void testRejectsManifestWithUntrustedSignatureAndDownloadsNothing() throws IOException {
		byte[] manifest = manifestJson("1.2.0", sha256Hex(JAR_BYTES), JAR_BYTES.length).getBytes(StandardCharsets.UTF_8);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, backendJson())
			.serve(MANIFEST_URL, manifest)
			.serve(MANIFEST_URL + ".sig", sign(FOREIGN_KEYS.getPrivate(), manifest).getBytes(StandardCharsets.US_ASCII))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(0, fetcher.downloadCount());
	}

	@Test
	void testRejectsJarWhoseSha256DoesNotMatchAndDeletesIt() throws IOException {
		byte[] manifest = manifestJson("1.2.0", sha256Hex("different jar".getBytes(StandardCharsets.UTF_8)), JAR_BYTES.length)
			.getBytes(StandardCharsets.UTF_8);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, backendJson())
			.serve(MANIFEST_URL, manifest)
			.serve(MANIFEST_URL + ".sig", sign(TRUSTED_KEYS.getPrivate(), manifest).getBytes(StandardCharsets.US_ASCII))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		try (Stream<Path> stagedFiles = Files.list(stagingDirectory)) {
			assertEquals(0, stagedFiles.count());
		}
	}

	private UpdateChecker checker(FakeUpdateFetcher fetcher) {
		return new UpdateChecker(fetcher, new SignatureVerifier(TRUSTED_KEYS.getPublic()), URI.create(BACKEND_URL), stagingDirectory);
	}

	private static byte[] backendJson() {
		return backendJson(SIGNATURE_URL);
	}

	private static byte[] backendJson(String signatureUrl) {
		return "{\"manifestUrl\":\"%s\",\"signatureUrl\":\"%s\"}".formatted(MANIFEST_URL, signatureUrl).getBytes(StandardCharsets.UTF_8);
	}

	private static String manifestJson(String version, String sha256, long size) {
		return """
			{"version":"%s","releasedAt":"2026-12-01T00:00:00Z","platforms":{"paper":{"file":"%s","sha256":"%s","size":%d}}}"""
			.formatted(version, JAR_FILE, sha256, size);
	}

	private static String sha256Hex(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is not available", exception);
		}
	}
}
