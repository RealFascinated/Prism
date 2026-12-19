package cc.fascinated.prism.minecraft.paper.update;

import cc.fascinated.prism.minecraft.update.InstallOutcome;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PaperUpdateInstallerTest {

	@TempDir
	Path serverRoot;

	@Test
	void testReplacesWaitingJarInUpdateFolderUnderRunningJarName() throws IOException {
		Path pluginsDirectory = serverRoot.resolve("plugins");
		Path runningJar = pluginsDirectory.resolve("prism-paper-1.1.0.jar");
		Path updateDirectory = pluginsDirectory.resolve("update");
		Files.createDirectories(updateDirectory);
		Files.write(updateDirectory.resolve("prism-paper-1.1.0.jar"), "older waiting jar".getBytes(StandardCharsets.UTF_8));
		Path verifiedJar = serverRoot.resolve("verified.jar");
		Files.write(verifiedJar, "new jar".getBytes(StandardCharsets.UTF_8));

		InstallOutcome outcome = new PaperUpdateInstaller(runningJar, pluginsDirectory).install("1.2.0", verifiedJar);

		Path installed = updateDirectory.resolve("prism-paper-1.1.0.jar");
		Assertions.assertEquals(new InstallOutcome.Installed(installed), outcome);
		Assertions.assertEquals("new jar", Files.readString(installed));
		try (var files = Files.list(updateDirectory)) {
			Assertions.assertEquals(List.of(installed), files.toList());
		}
	}

	@Test
	void regressionRefusesRemappedCopyOutsidePluginsFolder() throws IOException {
		Path pluginsDirectory = serverRoot.resolve("plugins");
		Path remappedJar = pluginsDirectory.resolve(".paper-remapped").resolve("prism-paper-1.1.0.jar");
		Files.createDirectories(remappedJar.getParent());
		Files.writeString(remappedJar, "remapped jar");
		Path verifiedJar = serverRoot.resolve("verified.jar");
		Files.writeString(verifiedJar, "new jar");

		InstallOutcome outcome = new PaperUpdateInstaller(remappedJar, pluginsDirectory).install("1.2.0", verifiedJar);

		Assertions.assertInstanceOf(InstallOutcome.Failed.class, outcome);
		Assertions.assertFalse(Files.exists(remappedJar.getParent().resolve("update")));
		Assertions.assertFalse(Files.exists(pluginsDirectory.resolve("update")));
	}
}
