package cc.fascinated.prism.minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Keeps the shared module free of server APIs. Source imports are scanned because a missing platform class
 * fails only at load time, and the class check proves the test classpath really lacks the server APIs.
 */
final class IsolationTest {

	private static final List<String> PLATFORM_PACKAGE_PREFIXES = List.of(
		"org.bukkit",
		"io.papermc",
		"org.spigotmc",
		"net.md_5",
		"com.velocitypowered"
	);

	private static final List<String> PLATFORM_CLASS_NAMES = List.of(
		"org.bukkit.Bukkit",
		"com.velocitypowered.api.proxy.ProxyServer"
	);

	private static final String REQUIRED_PACKAGE_PREFIX = "cc.fascinated.prism.minecraft";

	@Test
	void testPlatformClassesAreNotOnClasspath() {
		for (String platformClassName : PLATFORM_CLASS_NAMES) {
			Assertions.assertThrows(ClassNotFoundException.class, () -> Class.forName(platformClassName, false, getClass().getClassLoader()), platformClassName);
		}
	}

	@Test
	void testCommonSourcesImportNoPlatformPackage() throws IOException {
		Path sourceRoot = Path.of("src/main/java");
		if (!Files.isDirectory(sourceRoot)) {
			return;
		}

		try (Stream<Path> paths = Files.walk(sourceRoot)) {
			for (Path sourceFile : paths.filter((path) -> path.toString().endsWith(".java")).toList()) {
				for (String line : Files.readAllLines(sourceFile)) {
					String trimmedLine = line.trim();
					if (trimmedLine.startsWith("package ")) {
						String packageName = trimmedLine.substring("package ".length(), trimmedLine.length() - 1);
						Assertions.assertTrue(packageName.startsWith(REQUIRED_PACKAGE_PREFIX), sourceFile + " declares " + packageName);
					}
					if (trimmedLine.startsWith("import ")) {
						String importedName = trimmedLine.substring("import ".length());
						for (String platformPackagePrefix : PLATFORM_PACKAGE_PREFIXES) {
							Assertions.assertFalse(importedName.startsWith(platformPackagePrefix + "."), sourceFile + " imports " + importedName);
						}
					}
				}
			}
		}
	}
}
