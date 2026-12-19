package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.releaseJson;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.sha256Hex;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.signRelease;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

final class UpdateCheckerTest {

	private static final String BACKEND_URL = "https://backend.example/api/v1/plugins/minecraft/update";
	private static final String JAR_FILE = "paper/prism-paper-1.2.0.jar";
	private static final String JAR_URL = "https://updates.example/prism/paper/prism-paper-1.2.0.jar";
	private static final String OTHER_FILE = "paper/other.jar";
	private static final String OTHER_URL = "https://updates.example/prism/paper/other.jar";
	private static final byte[] JAR_BYTES = "verified jar contents".getBytes(StandardCharsets.UTF_8);
	private static final String JAR_SHA256 = sha256Hex(JAR_BYTES);
	private static final long JAR_SIZE = JAR_BYTES.length;
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();
	private static final KeyPair FOREIGN_KEYS = generateKeyPair();
	private static final String SIGNATURE = signRelease(TRUSTED_KEYS.getPrivate(), "1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE);

	@TempDir
	Path stagingDirectory;

	@Test
	void testStagesVerifiedJarForNewerVersion() throws IOException {
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, releaseJson("1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE, JAR_URL, SIGNATURE).getBytes(StandardCharsets.UTF_8))
			.serve(JAR_URL, JAR_BYTES);

		UpdateCheckResult.StagedReady staged = assertInstanceOf(UpdateCheckResult.StagedReady.class, checker(fetcher).check("1.1.0", "paper"));

		assertEquals("1.2.0", staged.version());
		assertArrayEquals(JAR_BYTES, Files.readAllBytes(staged.stagedJar()));
	}

	@ParameterizedTest(name = "{0} changed after signing is rejected")
	@MethodSource("tamperedReleases")
	void testRejectsSignedFieldChangedAfterSigning(String changedField, String tamperedRelease) {
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, tamperedRelease.getBytes(StandardCharsets.UTF_8))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(0, fetcher.downloadCount());
	}

	@Test
	void testRejectsReleaseSignedWithForeignKeyAndDownloadsNothing() {
		String foreignSignature = signRelease(FOREIGN_KEYS.getPrivate(), "1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, releaseJson("1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE, JAR_URL, foreignSignature).getBytes(StandardCharsets.UTF_8))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(0, fetcher.downloadCount());
	}

	@Test
	void testRejectsDownloadUrlThatDoesNotEndWithSignedFileAndDownloadsNothing() {
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, releaseJson("1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE, OTHER_URL, SIGNATURE).getBytes(StandardCharsets.UTF_8))
			.serve(OTHER_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(0, fetcher.downloadCount());
	}

	@Test
	void testDeletesDownloadWhoseSha256DoesNotMatchSignedRelease() throws IOException {
		String signedOtherSha256 = sha256Hex("different jar".getBytes(StandardCharsets.UTF_8));
		String signature = signRelease(TRUSTED_KEYS.getPrivate(), "1.2.0", JAR_FILE, signedOtherSha256, JAR_SIZE);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, releaseJson("1.2.0", JAR_FILE, signedOtherSha256, JAR_SIZE, JAR_URL, signature).getBytes(StandardCharsets.UTF_8))
			.serve(JAR_URL, JAR_BYTES);

		assertInstanceOf(UpdateCheckResult.Rejected.class, checker(fetcher).check("1.1.0", "paper"));
		assertEquals(1, fetcher.downloadCount());
		try (Stream<Path> stagedFiles = Files.list(stagingDirectory)) {
			assertEquals(0, stagedFiles.count());
		}
	}

	static Stream<Arguments> tamperedReleases() {
		return Stream.of(
			Arguments.of("version", releaseJson("1.2.9", JAR_FILE, JAR_SHA256, JAR_SIZE, JAR_URL, SIGNATURE)),
			Arguments.of("file", releaseJson("1.2.0", OTHER_FILE, JAR_SHA256, JAR_SIZE, OTHER_URL, SIGNATURE)),
			Arguments.of("sha256", releaseJson("1.2.0", JAR_FILE, sha256Hex("other jar".getBytes(StandardCharsets.UTF_8)), JAR_SIZE, JAR_URL, SIGNATURE)),
			Arguments.of("size", releaseJson("1.2.0", JAR_FILE, JAR_SHA256, JAR_SIZE + 1, JAR_URL, SIGNATURE)));
	}

	private UpdateChecker checker(FakeUpdateFetcher fetcher) {
		return new UpdateChecker(fetcher, new SignatureVerifier(TRUSTED_KEYS.getPublic()), URI.create(BACKEND_URL), stagingDirectory);
	}
}
