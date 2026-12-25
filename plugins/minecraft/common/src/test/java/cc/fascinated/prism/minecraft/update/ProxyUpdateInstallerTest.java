package cc.fascinated.prism.minecraft.update;

import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProxyUpdateInstallerTest {

	@TempDir
	Path root;

	@Test
	void testSwapsRunningJarWhenShutdownHookRuns() throws IOException {
		Path plugins = Files.createDirectories(root.resolve("plugins"));
		Path runningJar = Files.writeString(plugins.resolve("prism-velocity.jar"), "old jar");
		Path verifiedJar = Files.writeString(root.resolve("verified.jar"), "new jar");
		List<Thread> hooks = new ArrayList<>();
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();

		InstallOutcome outcome = new ProxyUpdateInstaller(runningJar, log, hooks::add).install("1.2.0", verifiedJar);

		Assertions.assertInstanceOf(InstallOutcome.Installed.class, outcome);
		Assertions.assertEquals("old jar", Files.readString(runningJar));
		Assertions.assertEquals(1, hooks.size());
		hooks.getFirst().run();
		Assertions.assertEquals("new jar", Files.readString(runningJar));
		Assertions.assertEquals(List.of("prism-velocity.jar"), fileNames(plugins));
		Assertions.assertTrue(log.warnings.isEmpty());
	}

	@Test
	void testFailsWithoutHookWhenRunningFileIsNotAJar() throws IOException {
		Path notJar = Files.writeString(root.resolve("prism-velocity.zip"), "old");
		Path verifiedJar = Files.writeString(root.resolve("verified.jar"), "new jar");
		List<Thread> hooks = new ArrayList<>();

		InstallOutcome outcome = new ProxyUpdateInstaller(notJar, new PluginHarness.RecordingLog(), hooks::add)
			.install("1.2.0", verifiedJar);

		Assertions.assertInstanceOf(InstallOutcome.Failed.class, outcome);
		Assertions.assertTrue(hooks.isEmpty());
		Assertions.assertEquals("old", Files.readString(notJar));
	}

	@Test
	void testKeepsCopyAndWarnsWhenSwapFails() throws IOException {
		Path runningJar = Files.writeString(root.resolve("prism-velocity.jar"), "old jar");
		Path verifiedJar = Files.writeString(root.resolve("verified.jar"), "new jar");
		List<Thread> hooks = new ArrayList<>();
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		new ProxyUpdateInstaller(runningJar, log, hooks::add).install("1.2.0", verifiedJar);
		Files.delete(runningJar);
		Files.createDirectories(runningJar.resolve("occupied"));

		hooks.getFirst().run();

		Path copy = root.resolve(fileNames(root).stream().filter((name) -> name.startsWith("prism-swap-")).findFirst().orElseThrow());
		Assertions.assertEquals("new jar", Files.readString(copy));
		Assertions.assertEquals(1, log.warnings.size());
		Assertions.assertTrue(log.warnings.getFirst().contains(copy.toString()), log.warnings.getFirst());
	}

	@Test
	void regressionStartupRemovesOnlyLeftoverSwapCopies() throws IOException {
		Path plugins = Files.createDirectories(root.resolve("plugins"));
		Files.writeString(plugins.resolve("prism-velocity.jar"), "running jar");
		Files.writeString(plugins.resolve("prism-swap-1234567890.part"), "copy from a crashed run");
		Files.writeString(plugins.resolve("prism-swap-notes.part"), "not an installer copy");

		new ProxyUpdateInstaller(plugins.resolve("prism-velocity.jar"), new PluginHarness.RecordingLog(), (hook) -> {});

		Assertions.assertEquals(Set.of("prism-velocity.jar", "prism-swap-notes.part"), Set.copyOf(fileNames(plugins)));
	}

	private static List<String> fileNames(Path directory) throws IOException {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map((file) -> file.getFileName().toString()).toList();
		}
	}
}
