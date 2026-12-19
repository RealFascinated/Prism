package cc.fascinated.prism.minecraft.update;

import java.net.URISyntaxException;
import java.nio.file.Path;

/**
 * Finds the file a plugin class was loaded from. That file is the one an update replaces, so every platform reads it the
 * same way.
 */
public final class RunningJar {

	/**
	 * Returns the file the class was loaded from. It is not checked to be a jar; the installer does that.
	 *
	 * @param pluginClass a class from the plugin's own jar
	 * @return the absolute path of the file
	 * @throws IllegalStateException when the code source location is not a valid URI
	 */
	public static Path locate(Class<?> pluginClass) {
		try {
			return Path.of(pluginClass.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
		} catch (URISyntaxException exception) {
			throw new IllegalStateException("The plugin jar location is not a valid URI", exception);
		}
	}
}
