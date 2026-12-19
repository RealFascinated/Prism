package cc.fascinated.prism.minecraft.update;

import static cc.fascinated.prism.minecraft.support.Ed25519TestKeys.generateKeyPair;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.releaseJson;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.sha256Hex;
import static cc.fascinated.prism.minecraft.support.UpdateReleaseFixtures.signRelease;

import cc.fascinated.prism.minecraft.support.FakeUpdateFetcher;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class UpdateServiceTest {

	private static final String BACKEND_URL = "https://backend.example/api/v1/plugins/minecraft/update";
	private static final String JAR_FILE = "paper/prism-paper-1.2.0.jar";
	private static final String JAR_URL = "https://updates.example/prism/paper/prism-paper-1.2.0.jar";
	private static final byte[] JAR_BYTES = "verified jar contents".getBytes(StandardCharsets.UTF_8);
	private static final KeyPair TRUSTED_KEYS = generateKeyPair();

	@TempDir
	Path stagingDirectory;

	@Test
	void testNewerVersionIsInstalledOnceAndAnnouncedOnce() throws Exception {
		String jarSha256 = sha256Hex(JAR_BYTES);
		String signature = signRelease(TRUSTED_KEYS.getPrivate(), "1.2.0", JAR_FILE, jarSha256, JAR_BYTES.length);
		FakeUpdateFetcher fetcher = new FakeUpdateFetcher()
			.serve(BACKEND_URL, releaseJson("1.2.0", JAR_FILE, jarSha256, JAR_BYTES.length, JAR_URL, signature).getBytes(StandardCharsets.UTF_8))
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
}
