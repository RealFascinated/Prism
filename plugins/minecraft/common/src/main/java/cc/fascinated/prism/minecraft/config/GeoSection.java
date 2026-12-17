package cc.fascinated.prism.minecraft.config;

/** The {@code geo} section: whether each player's country is estimated on entry. */
@ConfigSection
public final class GeoSection {

	@ConfigKey(comment = "Estimate each player's country on entry. Set to false to turn this off.")
	public boolean enabled = true;
}
