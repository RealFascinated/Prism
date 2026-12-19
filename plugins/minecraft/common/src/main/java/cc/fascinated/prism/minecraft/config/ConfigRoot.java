package cc.fascinated.prism.minecraft.config;

/**
 * The sections every platform's config root has. The runtime reads the connection, identity and geography settings
 * through these, while each platform reads its own sections from its concrete root.
 */
public interface ConfigRoot {

	PrismSection prism();

	ServerSection server();

	GeoSection geo();

	SessionsSection sessions();

	UpdatesSection updates();

	/**
	 * The collector settings of this platform. The collectors are registered on a connection when it opens, so a change
	 * to them only takes effect on a new connection; the runtime compares them with {@code equals}.
	 *
	 * @return the platform's collectors section
	 */
	Object collectors();
}
