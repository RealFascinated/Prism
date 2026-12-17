package cc.fascinated.prism.minecraft.support;

import cc.fascinated.prism.minecraft.config.PluginCollectors;
import cc.fascinated.prism.minecraft.config.PluginConfigFile;
import cc.fascinated.prism.minecraft.config.PluginSessions;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** An in-memory config file that can be told to refuse writes. */
public final class MemoryConfigFile implements PluginConfigFile {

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
	public MemoryConfigFile(String text, String defaultText) {
		this(text, defaultText, paperPaths());
	}

	/**
	 * Creates the file with the platform-only paths it accepts.
	 *
	 * @param text the current content, or null when the file does not exist
	 * @param defaultText the packaged defaults
	 * @param platformPaths the platform-only paths the file accepts
	 */
	public MemoryConfigFile(String text, String defaultText, Set<String> platformPaths) {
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

	private static Set<String> paperPaths() {
		Set<String> paths = new HashSet<>(PluginSessions.PATHS);
		paths.addAll(PluginCollectors.PATHS);
		return Set.copyOf(paths);
	}

	public String currentText() {
		return text;
	}

	public void replaceText(String newText) {
		text = newText;
	}

	public void failWrites() {
		writesFail = true;
	}

	public int writeCount() {
		return writeCount;
	}
}
