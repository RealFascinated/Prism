package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/**
 * One collector reading: whether it is sent and how often. Each collector's key comment is set on its field in the
 * parent section, because the same class serves several readings.
 */
@ConfigSection
public class ReadingSection {

	@ConfigKey(comment = "Set to false to stop sending this reading.")
	public boolean enabled;

	@ConfigKey(comment = "How often this reading is sent.")
	@DurationRange(min = "5s", max = "5m")
	public Duration interval;

	public ReadingSection(boolean enabled, Duration interval) {
		this.enabled = enabled;
		this.interval = interval;
	}
}
