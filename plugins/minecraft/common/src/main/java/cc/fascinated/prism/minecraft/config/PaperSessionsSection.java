package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The session settings of a Paper backend, which can see player movement and input. */
@ConfigSection
public final class PaperSessionsSection extends SessionsSection {

	@ConfigKey(comment = "Stop counting active time after 10s to 30m without movement.")
	@DurationRange(min = "10s", max = "30m")
	public Duration afkTimeout = Duration.ofMinutes(1);

	@ConfigKey(comment = "Count controls and interactions while standing still.")
	public boolean countInput = false;
}
