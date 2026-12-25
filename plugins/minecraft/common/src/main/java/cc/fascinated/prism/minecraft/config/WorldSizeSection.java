package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The world-size reading. It is read far less often than the others, so its interval range is wider. */
@ConfigSection
public final class WorldSizeSection {

	@ConfigKey(comment = "Set to false to stop sending this reading.")
	public boolean enabled = true;

	@ConfigKey(comment = "How often this reading is sent. Choose 5m to 60m.")
	@DurationRange(min = "5m", max = "60m")
	public Duration interval = Duration.ofMinutes(30);
}
