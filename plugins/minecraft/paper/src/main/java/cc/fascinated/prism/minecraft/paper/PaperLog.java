package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.minecraft.PluginLog;
import java.util.logging.Logger;

/** The server console, through the plugin's logger. */
final class PaperLog implements PluginLog {

	private final Logger logger;

	/**
	 * Creates the console log.
	 *
	 * @param logger the plugin's logger
	 */
	PaperLog(Logger logger) {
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
