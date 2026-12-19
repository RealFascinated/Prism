package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The {@code updates} section every platform has: whether Prism checks for new plugin versions and how often. */
@ConfigSection
public final class UpdatesSection {

	@ConfigKey(comment = "Download new Prism versions and apply them on the next restart. Set to false to turn this off. Changes take effect after a restart.")
	public boolean enabled = true;

	@ConfigKey(comment = "How often to check for a new Prism version. Choose 15m to 1440m.")
	@DurationRange(min = "15m", max = "1440m")
	public Duration checkInterval = Duration.ofMinutes(360);
}
