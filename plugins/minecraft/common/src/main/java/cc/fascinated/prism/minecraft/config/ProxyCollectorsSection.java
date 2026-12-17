package cc.fascinated.prism.minecraft.config;

import java.time.Duration;

/** The {@code collectors} section of a proxy: the only reading a proxy can send is its player count. */
@ConfigSection
public final class ProxyCollectorsSection {

	@ConfigKey(comment = "Players connected to this proxy.")
	public ReadingSection online = new ReadingSection(true, Duration.ofSeconds(10));

	@Override
	public boolean equals(Object other) {
		return other instanceof ProxyCollectorsSection otherCollectors && online.equals(otherCollectors.online);
	}

	@Override
	public int hashCode() {
		return online.hashCode();
	}
}
