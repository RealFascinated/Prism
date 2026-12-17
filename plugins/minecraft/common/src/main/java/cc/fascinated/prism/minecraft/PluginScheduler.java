package cc.fascinated.prism.minecraft;

import java.time.Duration;

/** The platform's timer. Adapters implement it on their own scheduler, so the shared code never touches a thread API. */
public interface PluginScheduler {

	/**
	 * Runs a task repeatedly, starting one interval from now.
	 *
	 * @param interval the time between two runs
	 * @param task what to run; it must not block the server's thread
	 * @return the action that stops the repetition
	 */
	Runnable scheduleRepeating(Duration interval, Runnable task);
}
