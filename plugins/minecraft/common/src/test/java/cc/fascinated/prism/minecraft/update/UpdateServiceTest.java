package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.sign;

import cc.fascinated.prism.minecraft.support.FakeUpdateFetcher;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class UpdateServiceTest {

	private static final String BACKEND_URL = "https://backend.example/api/v1/plugins/minecraft/update";
	private static final String MANIFEST_URL = "https://updates.example/prism/manifest.json";
	private static final String SIGNATURE_URL = "https://updates.example/prism/manifest.json.sig";
	private static final String JAR_FILE = "paper/prism-paper-1.2.0.jar";
	private static final String JAR_URL = "https://updates.example/prism/paper/prism-paper-1.2.0.jar";
	private static final byte[] JAR_BYTES = "verified jar contents".getBytes(StandardCharsets.UTF_8);
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();

	@TempDir
	Path stagingDirectory;

	@Test
	void testNewerVersionIsInstalledOnceAndAnnouncedOnce() throws Exception {
		byte[] manifest = manifestJson("1.2.0", sha256Hex(JAR_BYTES), JAR_BYTES.length).getBytes(StandardCharsets.UTF_8);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, ("{\"manifestUrl\":\"" + MANIFEST_URL + "\",\"signatureUrl\":\"" + SIGNATURE_URL + "\"}").getBytes(StandardCharsets.UTF_8))
			.serve(MANIFEST_URL, manifest)
			.serve(SIGNATURE_URL, sign(TRUSTED_KEYS.getPrivate(), manifest).getBytes(StandardCharsets.US_ASCII))
			.serve(JAR_URL, JAR_BYTES);
		UpdateChecker checker = new UpdateChecker(fetcher, new SignatureVerifier(TRUSTED_KEYS.getPublic()), URI.create(BACKEND_URL), stagingDirectory);
		List<String> installedVersions = new ArrayList<>();
		List<String> announcedVersions = new ArrayList<>();
		UpdateService service = new UpdateService(new PluginHarness.ManualScheduler(), checker,
			(version, verifiedJar) -> {
				installedVersions.add(version);
				return new InstallOutcome.Installed(verifiedJar);
			},
			new PluginHarness.RecordingLog(), Clock.systemUTC(), stagingDirectory, "paper", "1.1.0", announcedVersions::add);

		service.checkNow();
		service.checkNow();

		Assertions.assertEquals(List.of("1.2.0"), installedVersions);
		Assertions.assertEquals(List.of("1.2.0"), announcedVersions);
		Assertions.assertEquals(1, fetcher.downloadCount());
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
