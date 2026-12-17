package cc.fascinated.prism.minecraft;

import java.io.IOException;
import java.util.Set;

/** An in-memory config file that can be told to refuse writes. */
final class MemoryConfigFile implements PluginConfigFile {

	private final String defaultText;
	private final Set<String> platformPaths;
	private String text;
	private boolean writesFail;
	private int writeCount;

	/**
	 * Creates a file that accepts the Paper settings, the platform the packaged defaults come from.
	 *
	 * @param text the current content, or null when the file does not exist
	 * @param defaultText the packaged defaults
	 */
	MemoryConfigFile(String text, String defaultText) {
		this(text, defaultText, PluginSessions.PATHS);
	}

	/**
	 * Creates the file with the platform-only paths it accepts.
	 *
	 * @param text the current content, or null when the file does not exist
	 * @param defaultText the packaged defaults
	 * @param platformPaths the platform-only paths the file accepts
	 */
	MemoryConfigFile(String text, String defaultText, Set<String> platformPaths) {
		this.text = text;
		this.defaultText = defaultText;
		this.platformPaths = platformPaths;
	}

	@Override
	public String readText() {
		return text;
	}

	@Override
	public void writeText(String newText) throws IOException {
		if (writesFail) {
			throw new IOException("disk is read-only");
		}
		text = newText;
		writeCount++;
	}

	@Override
	public String defaultText() {
		return defaultText;
	}

	@Override
	public Set<String> platformPaths() {
		return platformPaths;
	}

	String currentText() {
		return text;
	}

	void replaceText(String newText) {
		text = newText;
	}

	void failWrites() {
		writesFail = true;
	}

	int writeCount() {
		return writeCount;
	}
}
