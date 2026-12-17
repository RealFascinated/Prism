package cc.fascinated.prism.minecraft.paper.vote;

import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import cc.fascinated.prism.minecraft.vote.VoteRecorder;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.model.VotifierEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Records the votes NuVotifier reports on this server. NuVotifier may deliver a vote off the server thread, so the
 * player lookup runs on the server thread. Only the site name and the voting username are read from the vote.
 * Registered only when the Votifier plugin is installed, because this class names NuVotifier's types.
 */
public final class NuVotifierVotes implements Listener {

	/** The name NuVotifier registers its plugin under. */
	public static final String PLUGIN_NAME = "Votifier";

	private final VoteRecorder recorder;
	private final ServerTasks tasks;

	/**
	 * Creates the listener.
	 *
	 * @param recorder records each vote and counts the ones it skips
	 * @param tasks moves the player lookup onto the server thread
	 */
	public NuVotifierVotes(VoteRecorder recorder, ServerTasks tasks) {
		this.recorder = recorder;
		this.tasks = tasks;
	}

	/**
	 * Hands a vote to the recorder on the server thread. The vote's address is never read.
	 *
	 * @param event the vote NuVotifier received
	 */
	@EventHandler
	public void onVote(VotifierEvent event) {
		Vote vote = event.getVote();
		String site = vote.getServiceName();
		String username = vote.getUsername();
		tasks.runOnServerThread(() -> recorder.record(site, username));
	}
}
