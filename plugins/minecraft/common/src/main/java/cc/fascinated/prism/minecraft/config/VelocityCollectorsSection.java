package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The {@code collectors} section of a Velocity proxy: the only reading a proxy can send is its player count. */
@ConfigSection
public final class VelocityCollectorsSection {

	@ConfigKey(comment = "Players connected to this proxy.")
	public ReadingSection online = new ReadingSection(true, Duration.ofSeconds(10));
}
