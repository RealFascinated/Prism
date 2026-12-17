package cc.fascinated.prism.minecraft;

import java.io.IOException;

/** An in-memory config file that can be told to refuse writes. */
final class MemoryConfigFile implements PluginConfigFile {

	private final String defaultText;
	private String text;
	private boolean writesFail;
	private int writeCount;

	/**
	 * Creates the file.
	 *
	 * @param text the current content, or null when the file does not exist
	 * @param defaultText the packaged defaults
	 */
	MemoryConfigFile(String text, String defaultText) {
		this.text = text;
		this.defaultText = defaultText;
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
