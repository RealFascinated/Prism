package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Runs the engine for as long as the backend does. Absent when {@code prism.actor-build.enabled} is false.
 */
@Component
@ConditionalOnProperty(prefix = "prism.actor-build", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EngineLoop implements SmartLifecycle {

	private static final Logger LOGGER = LoggerFactory.getLogger(EngineLoop.class);
	private static final long STOP_MILLIS = 20_000;

	private final ActorEngine engine;
	private final EngineJobRunner jobRunner;
	private final long intervalMillis;
	private volatile Thread thread;

	/**
	 * Creates the loop.
	 *
	 * @param engine     the engine
	 * @param jobRunner  runs its long jobs; the end of one starts the next pass early
	 * @param properties the time between two passes
	 */
	public EngineLoop(ActorEngine engine, EngineJobRunner jobRunner, ActorBuildProperties properties) {
		this.engine = engine;
		this.jobRunner = jobRunner;
		this.intervalMillis = properties.tickInterval().toMillis();
	}

	@Override
	public void start() {
		Thread starting = Thread.ofPlatform().name("actor-engine").daemon().unstarted(this::run);
		thread = starting; // before it runs, because the loop ends as soon as it is not the current thread
		starting.start();
	}

	private void run() {
		while (thread == Thread.currentThread()) {
			long started = System.nanoTime();
			try {
				engine.tick();
			} catch (RuntimeException exception) {
				LOGGER.warn("Publishing actor data failed and is tried again", exception);
			} catch (Error error) {
				LOGGER.error("The actor engine starts over after an error", error);
				engine.startOver();
			}
			long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
			try {
				jobRunner.awaitFinished(Math.max(1, intervalMillis - elapsedMillis));
			} catch (InterruptedException exception) {
				return;
			}
		}
	}

	@Override
	public void stop() {
		Thread stopping = thread;
		thread = null;
		if (stopping == null) {
			return;
		}
		stopping.interrupt();
		try {
			stopping.join(STOP_MILLIS);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
		if (!stopping.isAlive()) {
			engine.close();
		}
	}

	@Override
	public boolean isRunning() {
		return thread != null;
	}
}
