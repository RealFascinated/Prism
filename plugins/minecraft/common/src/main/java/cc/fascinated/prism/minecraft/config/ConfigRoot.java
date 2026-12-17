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
}
