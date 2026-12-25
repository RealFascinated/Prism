package cc.fascinated.prism.client;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/**
 * Polls a condition that a background thread will make true, so tests wait for the event instead of sleeping a fixed time.
 */
final class Await {

	private static final Duration TIMEOUT = Duration.ofSeconds(5);
	private static final long POLL_MILLIS = 5;

	/**
	 * Polls the condition until it holds.
	 *
	 * @param condition the condition to wait for
	 * @throws AssertionError if the condition still does not hold after five seconds
	 * @throws InterruptedException if the waiting thread is interrupted
	 */
	static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
		long deadline = System.nanoTime() + TIMEOUT.toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition not met in time");
			}
			Thread.sleep(POLL_MILLIS);
		}
	}
}
