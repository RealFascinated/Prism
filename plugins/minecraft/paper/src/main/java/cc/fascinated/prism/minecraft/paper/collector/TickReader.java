package cc.fascinated.prism.minecraft.paper.collector;

import java.util.concurrent.CompletionStage;

/**
 * Reads the tick performance of the running server. Paper reads it from the global tick loop; Folia samples its regions
 * on their owning threads. Implementations never block the server's threads.
 */
public interface TickReader {

	/**
	 * Starts one reading. The stage completes with the readings that were available; it never waits for a tick.
	 *
	 * @return the stage with the reading
	 */
	CompletionStage<TickSnapshot> read();
}
