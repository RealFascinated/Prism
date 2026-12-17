package cc.fascinated.prism.client.lifecycle;

import cc.fascinated.prism.client.Actor;

import java.util.List;

/**
 * Measures how long each actor was active. The lifecycle calls {@link #begin} when an actor joins, {@link #drain} at
 * every heartbeat and at quit, and {@link #release} after the quit. Times are monotonic nanoseconds, so wall clock
 * changes do not move them.
 */
public interface ActivitySource {

	/**
	 * Starts measuring an actor. Time before the first drain belongs to the first window.
	 *
	 * @param actor the actor that joined
	 * @param nowNanos the monotonic clock now
	 */
	void begin(Actor actor, long nowNanos);

	/**
	 * Returns the windows since the previous drain, oldest first, and starts the next one at {@code nowNanos}. An actor
	 * that was never begun, or whose window is empty, gets no windows.
	 *
	 * @param actor the actor
	 * @param nowNanos the monotonic clock now
	 * @return the windows, each at most 300000 ms, possibly empty
	 */
	List<ActivityWindow> drain(Actor actor, long nowNanos);

	/**
	 * Forgets an actor after its quit, so the source holds nothing for players who left.
	 *
	 * @param actor the actor that quit
	 */
	void release(Actor actor);
}
