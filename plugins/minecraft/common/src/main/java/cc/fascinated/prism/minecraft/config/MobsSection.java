package cc.fascinated.prism.minecraft.config;

import java.time.Duration;
import java.util.Objects;

/** The mob reading, which also caps how many mob types get their own series. */
@ConfigSection
public final class MobsSection extends ReadingSection {

	@ConfigKey(comment = "Show 1 to 256 types. The rest appear as other.")
	@IntRange(min = 1, max = 256)
	public int maxTypes = 64;

	public MobsSection() {
		super(true, Duration.ofSeconds(30));
	}

	@Override
	public boolean equals(Object other) {
		return super.equals(other) && maxTypes == ((MobsSection) other).maxTypes;
	}

	@Override
	public int hashCode() {
		return Objects.hash(super.hashCode(), maxTypes);
	}
}
