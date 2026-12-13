package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class UsageCountersTests {

	private final UsageCounters counters = new UsageCounters();

	@Test
	void countersAddUpUnderConcurrentWriters() throws Exception {
		UUID projectId = UUID.randomUUID();
		ExecutorService executor = Executors.newFixedThreadPool(8);
		for (int task = 0; task < 8; task++) {
			executor.submit(() -> {
				for (int i = 0; i < 1000; i++) {
					counters.recordBatch(projectId, 10);
					counters.recordEvents(projectId, 2, 1);
				}
			});
		}
		executor.shutdown();
		assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

		assertThat(counters.drain().get(projectId)).isEqualTo(new UsageTotals(16000, 80000, 8000, 8000, 0));
		assertThat(counters.drain()).isEmpty();
	}
}
