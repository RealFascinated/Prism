package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The session settings every platform accepts. Paper adds its own keys in {@link PaperSessionsSection}. */
@ConfigSection
public class SessionsSection {

	@ConfigKey(comment = "Count a reconnect to this server within 0s to 5m as the same visit. Time offline is excluded.")
	@DurationRange(min = "0s", max = "5m")
	public Duration rejoinGrace = Duration.ofMinutes(1);
}
