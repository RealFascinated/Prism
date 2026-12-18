package cc.fascinated.prism.minecraft.paper;

import java.util.function.Predicate;

/**
 * Identifies the server software Prism should register this plugin as. Paper forks report their own name instead of
 * Paper, so the software is decided from Folia's marker class rather than the server name.
 */
public final class ServerSoftware {

	/** A class only the Folia server ships; its presence means regionized scheduling is available. */
	static final String FOLIA_MARKER = "io.papermc.paper.threadedregions.RegionizedServer";

	/**
	 * Whether the running server is Folia, detected by its own class.
	 *
	 * @return true on Folia
	 */
	public static boolean isFolia() {
		return isFolia(ServerSoftware::classPresent);
	}

	/**
	 * The software name Prism accepts for the running server.
	 *
	 * @return {@code folia} on Folia, otherwise {@code paper}
	 */
	public static String name() {
		return name(ServerSoftware::classPresent);
	}

	/**
	 * Whether the server has the Folia marker class, using the given check so tests can supply the answer.
	 *
	 * @param classPresent whether a class name is on the server's classpath
	 * @return true on Folia
	 */
	static boolean isFolia(Predicate<String> classPresent) {
		return classPresent.test(FOLIA_MARKER);
	}

	/**
	 * Picks the software name Prism accepts from the given Folia marker check.
	 *
	 * @param classPresent whether a class name is on the server's classpath
	 * @return {@code folia} on Folia, otherwise {@code paper}
	 */
	static String name(Predicate<String> classPresent) {
		return isFolia(classPresent) ? "folia" : "paper";
	}

	private static boolean classPresent(String className) {
		try {
			Class.forName(className, false, ServerSoftware.class.getClassLoader());
			return true;
		} catch (ClassNotFoundException notFolia) {
			return false;
		}
	}
}
