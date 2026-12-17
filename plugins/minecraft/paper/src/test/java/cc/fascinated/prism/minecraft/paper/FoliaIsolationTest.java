package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Checks that the Paper classes never link to Folia's tick reading. Folia's class is only loaded by name, so a
 * class-file reference to it would make Paper fail with a missing class.
 */
final class FoliaIsolationTest {

	private static final String FOLIA_TICKS_REFERENCE = "cc/fascinated/prism/minecraft/paper/collector/FoliaTicks";

	@Test
	void testPaperClassesNeverReferenceFoliaTicks() throws IOException, java.net.URISyntaxException {
		Path mainClasses = Path.of(ServerTasks.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		List<Path> classFiles;
		try (Stream<Path> files = Files.walk(mainClasses)) {
			classFiles = files.filter((file) -> file.toString().endsWith(".class")).toList();
		}

		Assertions.assertFalse(classFiles.isEmpty(), "no compiled Paper classes found in " + mainClasses);
		for (Path classFile : classFiles) {
			String content = new String(Files.readAllBytes(classFile), StandardCharsets.ISO_8859_1);
			Assertions.assertFalse(content.contains(FOLIA_TICKS_REFERENCE), classFile + " links to FoliaTicks");
		}
	}
}
