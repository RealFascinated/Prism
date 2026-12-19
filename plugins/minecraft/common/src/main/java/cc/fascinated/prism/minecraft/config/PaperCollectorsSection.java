package cc.fascinated.prism.minecraft.config;

import java.time.Duration;
import java.util.Objects;

/** The {@code collectors} section of a Paper backend: every server reading it sends. */
@ConfigSection
public final class PaperCollectorsSection {

	@ConfigKey(comment = "Players on this server.")
	public ReadingSection online = new ReadingSection(true, Duration.ofSeconds(10));

	@ConfigKey(comment = "Server tick performance, or sampled regional tick performance on Folia.")
	public ReadingSection ticks = new ReadingSection(true, Duration.ofSeconds(15));

	@ConfigKey(comment = "Memory used by the server.")
	public ReadingSection memory = new ReadingSection(true, Duration.ofSeconds(15));

	@ConfigKey(comment = "Garbage collections and their pause time, per JVM collector.")
	public ReadingSection gc = new ReadingSection(true, Duration.ofSeconds(15));

	@ConfigKey(comment = "Loaded chunks and entities in each world.")
	public ReadingSection worlds = new ReadingSection(true, Duration.ofSeconds(30));

	@ConfigKey(comment = "Loaded mobs by type.")
	public MobsSection mobs = new MobsSection();

	@ConfigKey(comment = "World size on disk.")
	public WorldSizeSection worldSize = new WorldSizeSection();

	@Override
	public boolean equals(Object other) {
		if (!(other instanceof PaperCollectorsSection otherCollectors)) {
			return false;
		}
		return online.equals(otherCollectors.online)
			&& ticks.equals(otherCollectors.ticks)
			&& memory.equals(otherCollectors.memory)
			&& gc.equals(otherCollectors.gc)
			&& worlds.equals(otherCollectors.worlds)
			&& mobs.equals(otherCollectors.mobs)
			&& worldSize.equals(otherCollectors.worldSize);
	}

	@Override
	public int hashCode() {
		return Objects.hash(online, ticks, memory, gc, worlds, mobs, worldSize);
	}
}
