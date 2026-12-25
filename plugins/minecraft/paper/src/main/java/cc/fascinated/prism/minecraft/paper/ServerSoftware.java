package cc.fascinated.prism.minecraft.paper;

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
		return classPresent(FOLIA_MARKER);
	}

	/**
	 * The software name Prism accepts for the running server.
	 *
	 * @return {@code folia} on Folia, otherwise {@code paper}
	 */
	public static String name() {
		return isFolia() ? "folia" : "paper";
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
