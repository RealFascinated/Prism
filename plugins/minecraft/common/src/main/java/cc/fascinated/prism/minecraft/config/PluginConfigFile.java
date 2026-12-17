package cc.fascinated.prism.minecraft.config;

import java.io.IOException;
import java.util.Set;

/**
 * Where a plugin keeps its config.yml. Each platform supplies the file, the packaged defaults and an atomic replace,
 * so the shared code never calls a platform file API.
 */
public interface PluginConfigFile {

	/**
	 * Reads the current file.
	 *
	 * @return the file's text, or null when the file does not exist yet
	 * @throws IOException when the file exists but cannot be read
	 */
	String readText() throws IOException;

	/**
	 * Replaces the whole file in one step, so a crash leaves either the old or the new content.
	 *
	 * @param text the complete new content
	 * @throws IOException when the content cannot be written
	 */
	void writeText(String text) throws IOException;

	/**
	 * Returns the config.yml packaged in the jar. It becomes the file's content on first start.
	 *
	 * @return the packaged defaults
	 * @throws IOException when the packaged resource cannot be read
	 */
	String defaultText() throws IOException;

	/**
	 * Lists the setting paths this platform accepts beyond the shared ones. Velocity has none, so the {@code sessions}
	 * settings are unknown there.
	 *
	 * @return the extra dotted paths, empty when the platform adds none
	 */
	default Set<String> platformPaths() {
		return Set.of();
	}
}
