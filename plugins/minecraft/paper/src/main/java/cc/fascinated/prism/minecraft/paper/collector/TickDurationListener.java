package cc.fascinated.prism.minecraft.paper.collector;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.function.DoubleConsumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Hands every Paper tick duration to the mspt histogram. The event fires on the tick thread once per tick, so the
 * listener only passes the value on. While no recorder is attached the durations are dropped, which is how a disabled
 * ticks reading stops sending mspt without unregistering the listener.
 */
public final class TickDurationListener implements Listener {

	private volatile DoubleConsumer recorder;

	/**
	 * Sends each tick duration to the recorder from now on, replacing the one attached before.
	 *
	 * @param recorder receives the tick duration in milliseconds, or null to stop recording
	 */
	public void attach(DoubleConsumer recorder) {
		this.recorder = recorder;
	}

	/**
	 * Records the duration of the tick that just ended.
	 *
	 * @param event the end of a tick, carrying its duration in milliseconds
	 */
	@EventHandler
	public void onTickEnd(ServerTickEndEvent event) {
		DoubleConsumer current = recorder;
		if (current != null) {
			current.accept(event.getTickDuration());
		}
	}
}
