package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class UsageCountersTests {

	private final UsageCounters counters = new UsageCounters();

	@Test
	void countersAddUpUnderConcurrentWritersAndDrains() throws Exception {
		UUID projectId = UUID.randomUUID();
		int writers = 8;
		AtomicInteger remaining = new AtomicInteger(writers);
		ExecutorService executor = Executors.newFixedThreadPool(writers + 1);
		for (int task = 0; task < writers; task++) {
			executor.submit(() -> {
				try {
					for (int i = 0; i < 1000; i++) {
						counters.recordBatch(projectId, 10);
						counters.recordEvents(projectId, 2, 1);
					}
				} finally {
					remaining.decrementAndGet();
				}
			});
		}
		List<UsageTotals> drained = new ArrayList<>();
		executor.submit(() -> {
			while (remaining.get() > 0) {
				drained.addAll(counters.drain().values());
			}
		});
		executor.shutdown();
		assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
		drained.addAll(counters.drain().values());

		long events = drained.stream().mapToLong(UsageTotals::events).sum();
		long rawBytes = drained.stream().mapToLong(UsageTotals::rawBytes).sum();
		long batches = drained.stream().mapToLong(UsageTotals::batches).sum();
		long rejected = drained.stream().mapToLong(UsageTotals::rejectedEvents).sum();
		assertThat(new UsageTotals(events, rawBytes, batches, rejected, 0))
			.isEqualTo(new UsageTotals(16000, 80000, 8000, 8000, 0));
		assertThat(counters.drain()).isEmpty();
	}
}
