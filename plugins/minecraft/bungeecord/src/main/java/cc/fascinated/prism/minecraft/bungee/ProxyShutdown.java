package cc.fascinated.prism.minecraft.bungee;

import java.lang.reflect.Field;
import java.util.function.BooleanSupplier;

/**
 * Tells whether a BungeeCord or Waterfall proxy is stopping. The proxy drops its players before it disables plugins,
 * and the plugin API has no query for this, so it reads the proxy's public {@code isRunning} field.
 */
public final class ProxyShutdown {

	/**
	 * Creates the check for one proxy.
	 *
	 * @param proxy the running proxy server
	 * @return true from the moment the proxy starts to stop
	 * @throws IllegalStateException when the proxy has no readable {@code isRunning} field
	 */
	public static BooleanSupplier detector(Object proxy) {
		try {
			Field running = proxy.getClass().getField("isRunning");
			running.getBoolean(proxy);
			return () -> {
				try {
					return !running.getBoolean(proxy);
				} catch (IllegalAccessException exception) {
					throw new IllegalStateException(exception);
				}
			};
		} catch (NoSuchFieldException | IllegalAccessException exception) {
			throw new IllegalStateException("This proxy does not report whether it is running", exception);
		}
	}
}
