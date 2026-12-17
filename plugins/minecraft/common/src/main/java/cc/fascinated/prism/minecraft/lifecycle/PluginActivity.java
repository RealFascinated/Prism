package cc.fascinated.prism.minecraft.lifecycle;

import java.util.Map;

/**
 * Live figures only the adapter can read, shown by {@code /prism status}.
 *
 * @param trackedPlayers the players whose visit is open right now
 * @param collectorReadings each collector's name with its last reading as text, in display order
 */
public record PluginActivity(int trackedPlayers, Map<String, String> collectorReadings) {

	/** Figures for an adapter that tracks nothing yet. */
	public static final PluginActivity NONE = new PluginActivity(0, Map.of());
}
