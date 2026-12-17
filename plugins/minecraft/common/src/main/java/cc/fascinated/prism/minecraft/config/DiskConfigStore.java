package cc.fascinated.prism.minecraft.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The config file on disk, such as {@code config.yml} in a plugin's data folder. Writes go to a temporary file beside it
 * and then replace it, so a crash never leaves a half-written config.
 *
 * @param file the config file
 */
public record DiskConfigStore(Path file) implements ConfigStore {

	@Override
	public String readText() throws IOException {
		if (!Files.exists(file)) {
			return null;
		}
		return Files.readString(file, StandardCharsets.UTF_8);
	}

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
}
