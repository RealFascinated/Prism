package cc.fascinated.prism.minecraft.config;

/** The {@code ping} reading of a Paper backend: each player's ping, sent with their heartbeat. */
@ConfigSection
public final class PingSection {

	@ConfigKey(comment = "Include each player’s ping in presence updates.")
	public boolean enabled = false;

	@Override
	public boolean equals(Object other) {
		return other instanceof PingSection otherPing && enabled == otherPing.enabled;
	}

	@Override
	public int hashCode() {
		return Boolean.hashCode(enabled);
	}
}
