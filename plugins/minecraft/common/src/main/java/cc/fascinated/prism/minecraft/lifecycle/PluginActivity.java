package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.minecraft.vote.VoteTally;
import java.util.Map;

/**
 * Live figures only the adapter can read, shown by the status command.
 *
 * @param trackedPlayers the players whose visit is open right now
 * @param collectorReadings each collector's name with its last reading as text, in display order
 * @param votes the vote counts, or null on a platform that does not record votes
 */
public record PluginActivity(int trackedPlayers, Map<String, String> collectorReadings, VoteTally votes) {

	/** Figures for an adapter that tracks nothing yet. */
	public static final PluginActivity NONE = new PluginActivity(0, Map.of(), null);
}
