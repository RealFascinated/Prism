package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.config.PluginCollectors;
import cc.fascinated.prism.minecraft.config.PluginConfigFile;
import cc.fascinated.prism.minecraft.config.PluginSessions;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Set;

/** The plugin's {@code config.yml} in its data folder, with the packaged defaults from the jar. */
public final class PaperConfigFile implements PluginConfigFile {

	private static final String DEFAULTS_RESOURCE = "/config.yml";

	private final Path file;

	/**
	 * Creates the config file handle.
	 *
	 * @param file the config.yml path in the plugin's data folder
	 */
	public PaperConfigFile(Path file) {
		this.file = file;
	}

	@Override
	public String readText() throws IOException {
		if (!Files.exists(file)) {
			return null;
		}
		return Files.readString(file, StandardCharsets.UTF_8);
	}

	/**
	 * Writes to a temporary file beside the config and moves it over the old one, so a crash never leaves a half-written
	 * config.
	 *
	 * @param text the complete new content
	 * @throws IOException when the file cannot be written or replaced
	 */
	@Override
	public void writeText(String text) throws IOException {
		Files.createDirectories(file.getParent());
		Path temporary = Files.createTempFile(file.getParent(), "config", ".tmp");
		try {
			Files.writeString(temporary, text, StandardCharsets.UTF_8);
			Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	@Override
	public Set<String> platformPaths() {
		Set<String> paths = new HashSet<>(PluginSessions.PATHS);
		paths.addAll(PluginCollectors.PATHS);
		return paths;
	}

	@Override
	public String defaultText() throws IOException {
		try (InputStream defaults = PaperConfigFile.class.getResourceAsStream(DEFAULTS_RESOURCE)) {
			if (defaults == null) {
				throw new IOException("The packaged " + DEFAULTS_RESOURCE + " is missing.");
			}
			return new String(defaults.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
