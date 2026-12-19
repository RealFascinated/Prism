package cc.fascinated.prism.minecraft.config;

/** The config root of a Paper server, the file a Paper plugin's {@code config.yml} is synced against. */
@ConfigSection
public final class PaperConfig implements ConfigRoot {

	@ConfigKey
	public PrismSection prism = new PrismSection();

	@ConfigKey
	public ServerSection server = new ServerSection();

	@ConfigKey
	public GeoSection geo = new GeoSection();

	@ConfigKey(comment = "Player activity and reconnects. Changes take effect after a restart.")
	public PaperSessionsSection sessions = new PaperSessionsSection();

	@ConfigKey(comment = "Turn off a reading to stop sending it. Choose intervals from 1s to 5m unless noted.")
	public PaperCollectorsSection collectors = new PaperCollectorsSection();

	@ConfigKey(comment = "Check for and download new Prism plugin versions. They apply on the next restart.")
	public UpdatesSection updates = new UpdatesSection();

	@Override
	public PrismSection prism() {
		return prism;
	}

	@Override
	public ServerSection server() {
		return server;
	}

	@Override
	public GeoSection geo() {
		return geo;
	}

	@Override
	public PaperSessionsSection sessions() {
		return sessions;
	}

	@Override
	public PaperCollectorsSection collectors() {
		return collectors;
	}

	@Override
	public UpdatesSection updates() {
		return updates;
	}
}
