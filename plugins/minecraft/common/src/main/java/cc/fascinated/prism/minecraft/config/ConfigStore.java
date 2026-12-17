package cc.fascinated.prism.minecraft.config;

import java.io.IOException;

/**
 * Where the config text lives. The engine reads it on every load and replaces it only when the synced text differs,
 * so an implementation needs no change tracking.
 */
public interface ConfigStore {

	/**
	 * Reads the current text.
	 *
	 * @return the text, or null when the file does not exist yet
	 * @throws IOException when the file exists but cannot be read
	 */
	String readText() throws IOException;

	/**
	 * Replaces the whole text in one step, so a crash leaves either the old or the new content.
	 *
	 * @param text the complete new content
	 * @throws IOException when the content cannot be written
	 */
	void writeText(String text) throws IOException;
}
