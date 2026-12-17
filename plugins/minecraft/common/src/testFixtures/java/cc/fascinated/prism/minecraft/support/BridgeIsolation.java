package cc.fascinated.prism.minecraft.support;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;

public final class BridgeIsolation {

	public static void check(Class<?> detector) throws IOException, URISyntaxException {
		String detectorName = detector.getSimpleName();
		Map<String, String> bridgeFiles = Map.of(
			"org/geysermc/floodgate/", detectorName + "$FloodgateBridge.class",
			"org/geysermc/geyser/", detectorName + "$GeyserBridge.class"
		);
		Path mainClasses = Path.of(detector.getProtectionDomain().getCodeSource().getLocation().toURI());
		try (Stream<Path> files = Files.walk(mainClasses)) {
			for (Path classFile : files.filter(path -> path.toString().endsWith(".class")).toList()) {
				String content = Files.readString(classFile, StandardCharsets.ISO_8859_1);
				for (Map.Entry<String, String> bridge : bridgeFiles.entrySet()) {
					if (content.contains(bridge.getKey()) && !classFile.getFileName().toString().equals(bridge.getValue())) {
						throw new AssertionError(classFile + " links to " + bridge.getKey());
					}
				}
			}
		}
	}
}
