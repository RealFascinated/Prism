package cc.fascinated.prism.minecraft.platform;

/** The server console. Callers never pass secret keys, client addresses or player names. */
public interface PluginLog {

	/**
	 * Writes an informational line.
	 *
	 * @param message the line, without secrets or personal data
	 */
	void info(String message);

	/**
	 * Writes a warning line.
	 *
	 * @param message the line, without secrets or personal data
	 */
	void warn(String message);
}
