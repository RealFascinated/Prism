package cc.fascinated.prism.minecraft.support;

import cc.fascinated.prism.minecraft.config.ConfigStore;
import java.io.IOException;

/** An in-memory config file that counts its writes and can be told to refuse them. */
public final class MemoryConfigStore implements ConfigStore {

	private String text;
	private boolean writesFail;
	private int writeCount;

	/**
	 * Creates the store.
	 *
	 * @param text the current content, or null when the file does not exist yet
	 */
	public MemoryConfigStore(String text) {
		this.text = text;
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

	/**
	 * Returns the content as it is now, without counting as a read.
	 *
	 * @return the current text, or null when the file does not exist
	 */
	public String currentText() {
		return text;
	}

	/**
	 * Replaces the content as an admin editing the file would, without counting as a write.
	 *
	 * @param newText the new content
	 */
	public void replaceText(String newText) {
		text = newText;
	}

	/** Makes every later write fail, as a read-only disk would. */
	public void failWrites() {
		writesFail = true;
	}

	/**
	 * Returns how many writes succeeded.
	 *
	 * @return the successful write count
	 */
	public int writeCount() {
		return writeCount;
	}
}
