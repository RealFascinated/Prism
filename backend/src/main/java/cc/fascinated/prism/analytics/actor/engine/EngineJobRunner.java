package cc.fascinated.prism.analytics.actor.engine;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Runs the long jobs of the engine beside its publishing.
 */
@Component
public class EngineJobRunner {

	private final ExecutorService executor = Executors.newCachedThreadPool(
		Thread.ofPlatform().name("actor-engine-job-", 0).daemon().factory());
	private final Semaphore finished = new Semaphore(0);

	/**
	 * Starts a job.
	 *
	 * @param job the job
	 * @param <T> the type of its result
	 * @return its result once it has finished
	 */
	public <T> Future<T> submit(Callable<T> job) {
		FutureTask<T> task = new FutureTask<>(job) {
			@Override
			protected void done() {
				finished.release();
			}
		};
		executor.execute(task);
		return task;
	}

	/**
	 * Waits until a job has finished since the last call, so that its result is taken up at once.
	 *
	 * @param millis the longest time to wait
	 * @throws InterruptedException when the waiting thread is interrupted
	 */
	void awaitFinished(long millis) throws InterruptedException {
		if (finished.tryAcquire(millis, TimeUnit.MILLISECONDS)) {
			finished.drainPermits();
		}
	}

	@PreDestroy
	void close() {
		executor.shutdownNow();
	}
}
