package cc.fascinated.prism.minecraft.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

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
			Set<PosixFilePermission> permissions = existingPermissions();
			if (permissions != null) {
				Files.setPosixFilePermissions(temporary, permissions);
			}
			Files.writeString(temporary, text, StandardCharsets.UTF_8);
			Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	/**
	 * Returns the permissions of the config file that a rewrite must keep. The temporary file is created owner-only, so
	 * without this a group-readable config would silently become owner-only on the next sync.
	 *
	 * @return the file's POSIX permissions, or null when the file does not exist yet or the platform has no POSIX permissions
	 * @throws IOException when the file exists but its permissions cannot be read
	 */
	private Set<PosixFilePermission> existingPermissions() throws IOException {
		if (!Files.exists(file) || Files.getFileAttributeView(file, PosixFileAttributeView.class) == null) {
			return null;
		}
		return Files.getPosixFilePermissions(file);
	}
}
