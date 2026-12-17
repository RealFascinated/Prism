package cc.fascinated.prism.minecraft.platform;

import java.time.Duration;

/**
 * The platform's threads. Adapters implement it on their own schedulers, so the shared code never touches a thread API.
 */
public interface PluginScheduler {

	/**
	 * Runs a task repeatedly, starting one interval from now.
	 *
	 * @param interval the time between two runs
	 * @param task what to run; it must not block the server's thread
	 * @return the action that stops the repetition
	 */
	Runnable scheduleRepeating(Duration interval, Runnable task);

	/**
	 * Runs a task off the server's main thread, for file reads, validation and closing connections that may wait.
	 *
	 * @param task what to run; it must not touch server state
	 */
	void runAsync(Runnable task);
}
