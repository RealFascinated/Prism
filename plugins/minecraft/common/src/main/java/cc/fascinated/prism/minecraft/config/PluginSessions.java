package cc.fascinated.prism.minecraft.config;

import java.time.Duration;
import java.util.Set;

/**
 * The {@code sessions} settings of a backend config.yml: how player activity and quick reconnects are counted. Only
 * platforms that report player visits accept these paths; {@link PluginConfigFile#platformPaths()} lists them.
 *
 * @param afkTimeout how long a player counts as active after the last movement, 10 seconds to 30 minutes
 * @param countInput whether controls and interactions also count as activity while the player stands still
 * @param rejoinGrace how long a reconnect joins the previous visit, 0 to 5 minutes; time offline is excluded
 */
public record PluginSessions(Duration afkTimeout, boolean countInput, Duration rejoinGrace) {

	public static final String AFK_TIMEOUT_PATH = "sessions.afk-timeout";
	public static final String COUNT_INPUT_PATH = "sessions.count-input";
	public static final String REJOIN_GRACE_PATH = "sessions.rejoin-grace";

	/** Every config path these settings may use. */
	public static final Set<String> PATHS = Set.of(AFK_TIMEOUT_PATH, COUNT_INPUT_PATH, REJOIN_GRACE_PATH);

	static final Duration AFK_TIMEOUT_MIN = Duration.ofSeconds(10);
	static final Duration AFK_TIMEOUT_MAX = Duration.ofMinutes(30);
	static final Duration REJOIN_GRACE_MAX = Duration.ofMinutes(5);

	/** The values a config uses until its owner changes them. */
	public static final PluginSessions DEFAULT = new PluginSessions(Duration.ofMinutes(1), false, Duration.ofMinutes(1));
}
