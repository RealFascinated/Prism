package cc.fascinated.prism.minecraft.paper.platform;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import java.util.logging.Logger;

/** The server console, through the plugin's logger. */
public final class PaperLog implements PluginLog {

	private final Logger logger;

	/**
	 * Creates the console log.
	 *
	 * @param logger the plugin's logger
	 */
	public PaperLog(Logger logger) {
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
