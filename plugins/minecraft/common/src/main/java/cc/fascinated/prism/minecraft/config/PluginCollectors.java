package cc.fascinated.prism.minecraft.config;

import java.time.Duration;
import java.util.Set;

/**
 * The {@code collectors} settings of a backend config.yml: which server readings are sent and how often. Only platforms
 * that read the server itself accept these paths; {@link PluginConfigFile#platformPaths()} lists them.
 *
 * @param online the number of players on this server
 * @param ticks tick performance: TPS and tick time on Paper, sampled regional tick performance on Folia
 * @param memory the heap in use
 * @param worlds loaded chunks and entities, in total and per world
 * @param mobs loaded mobs by type
 * @param worldSize the size of each world folder on disk
 */
public record PluginCollectors(Reading online, Reading ticks, Reading memory, Reading worlds, Mobs mobs, Reading worldSize) {

	public static final String ONLINE_PATH = "collectors.online";
	public static final String TICKS_PATH = "collectors.ticks";
	public static final String MEMORY_PATH = "collectors.memory";
	public static final String WORLDS_PATH = "collectors.worlds";
	public static final String MOBS_PATH = "collectors.mobs";
	public static final String WORLD_SIZE_PATH = "collectors.world-size";
	public static final String MAX_TYPES_PATH = "collectors.mobs.max-types";

	/** Every config path these settings may use. */
	public static final Set<String> PATHS = Set.of(
		ONLINE_PATH + ".enabled", ONLINE_PATH + ".interval",
		TICKS_PATH + ".enabled", TICKS_PATH + ".interval",
		MEMORY_PATH + ".enabled", MEMORY_PATH + ".interval",
		WORLDS_PATH + ".enabled", WORLDS_PATH + ".interval",
		MOBS_PATH + ".enabled", MOBS_PATH + ".interval", MAX_TYPES_PATH,
		WORLD_SIZE_PATH + ".enabled", WORLD_SIZE_PATH + ".interval"
	);

	static final Duration INTERVAL_MIN = Duration.ofSeconds(5);
	static final Duration INTERVAL_MAX = Duration.ofMinutes(5);
	static final Duration WORLD_SIZE_INTERVAL_MIN = Duration.ofMinutes(5);
	static final Duration WORLD_SIZE_INTERVAL_MAX = Duration.ofMinutes(60);
	static final int MAX_TYPES_MIN = 1;
	static final int MAX_TYPES_MAX = 256;

	/** The values a config uses until its owner changes them. */
	public static final PluginCollectors DEFAULT = new PluginCollectors(
		new Reading(true, Duration.ofSeconds(10)),
		new Reading(true, Duration.ofSeconds(15)),
		new Reading(true, Duration.ofSeconds(15)),
		new Reading(true, Duration.ofSeconds(30)),
		new Mobs(true, Duration.ofSeconds(30), 64),
		new Reading(true, Duration.ofMinutes(30))
	);

	/**
	 * One reading that is sent on its own interval.
	 *
	 * @param enabled whether the reading is sent
	 * @param interval the time between two readings
	 */
	public record Reading(boolean enabled, Duration interval) {
	}

	/**
	 * The mob reading, which also limits how many mob types get their own series.
	 *
	 * @param enabled whether the reading is sent
	 * @param interval the time between two readings
	 * @param maxTypes how many mob types get their own series, 1 to 256; the rest are summed as {@code other}
	 */
	public record Mobs(boolean enabled, Duration interval, int maxTypes) {
	}
}
