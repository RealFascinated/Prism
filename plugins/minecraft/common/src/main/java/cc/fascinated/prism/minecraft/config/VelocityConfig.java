package cc.fascinated.prism.minecraft.config;

/** The config root of a Velocity proxy. It shares its sections with {@link PaperConfig} where the keys match. */
@ConfigSection
public final class VelocityConfig {

	@ConfigKey
	public PrismSection prism = new PrismSection();

	@ConfigKey
	public ServerSection server = new ServerSection();

	@ConfigKey
	public GeoSection geo = new GeoSection();

	@ConfigKey(comment = "Player activity and reconnects. Changes take effect after a restart.")
	public SessionsSection sessions = new SessionsSection();

	@ConfigKey(comment = "Turn off a reading to stop sending it. Choose intervals from 5s to 5m unless noted.")
	public VelocityCollectorsSection collectors = new VelocityCollectorsSection();
}
