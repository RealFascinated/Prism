package cc.fascinated.prism.analytics.actor.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class EngineLoopTests {

	private static final int LOOPS = 64;
	private static final int STARTS = 500;

	/**
	 * A thread that ran before {@code start} had stored it took itself for stopped and ended, so the backend never
	 * published. That needs the starting thread to be interrupted at the wrong moment, hence more loops than processors.
	 */
	@Test
	void regressionEveryStartRunsTheEngine() throws Exception {
		try (ExecutorService starters = Executors.newFixedThreadPool(LOOPS)) {
			List<Future<Boolean>> results = new ArrayList<>();
			for (int i = 0; i < LOOPS; i++) {
				results.add(starters.submit(EngineLoopTests::everyStartRunsAPass));
			}
			for (Future<Boolean> result : results) {
				assertThat(result.get()).isTrue();
			}
		}
	}

	private static boolean everyStartRunsAPass() throws InterruptedException {
		Semaphore passes = new Semaphore(0);
		ActorEngine engine = mock(ActorEngine.class, withSettings().stubOnly());
		doAnswer((invocation) -> {
			passes.release();
			return null;
		}).when(engine).tick();
		EngineLoop loop = new EngineLoop(engine, new EngineJobRunner(), new ActorBuildProperties(Duration.ZERO,
			Duration.ofMinutes(1), Duration.ZERO, Duration.ZERO, Duration.ZERO, 1, DataSize.ofBytes(1), DataSize.ofBytes(1), 1));
		for (int i = 0; i < STARTS; i++) {
			loop.start();
			boolean ran = passes.tryAcquire(5, TimeUnit.SECONDS);
			loop.stop();
			if (!ran) {
				return false;
			}
		}
		return true;
	}
}
