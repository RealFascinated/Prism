package cc.fascinated.prism.support;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.awaitility.core.ThrowingRunnable;

/**
 * Polls an assertion until background work (scheduled tasks, deletions, retention) has landed. The deadline is generous
 * because the shared containers are slow on a busy machine.
 */
public final class Await {

	/** The longest a background effect may take before the test fails. */
	public static final Duration DEADLINE = Duration.ofSeconds(60);

	/**
	 * Retries the assertion until it passes or the deadline expires.
	 *
	 * @param assertion the assertion to retry
	 */
	public static void untilAsserted(ThrowingRunnable assertion) {
		await().atMost(DEADLINE).untilAsserted(assertion);
	}
}
