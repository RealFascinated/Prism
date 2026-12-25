package cc.fascinated.prism.minecraft.platform;

import java.util.logging.Logger;

/** Writes plugin log lines to a java.util.logging logger, which Paper and BungeeCord both provide. */
public final class JavaUtilLog implements PluginLog {

	private final Logger logger;

	/**
	 * Creates the log.
	 *
	 * @param logger the plugin's logger
	 */
	public JavaUtilLog(Logger logger) {
		this.logger = logger;
	}

	@Override
	public void info(String message) {
		logger.info(message);
	}

	@Override
	public void warn(String message) {
		logger.warning(message);
	}
}
