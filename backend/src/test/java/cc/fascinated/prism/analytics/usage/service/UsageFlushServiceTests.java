package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import cc.fascinated.prism.analytics.usage.dto.UsageTotals;
import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class UsageFlushServiceTests {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-04T23:59:59Z"), ZoneOffset.UTC);

	private final UsageCounters counters = new UsageCounters();
	private final ProjectUsageRepository repository = mock(ProjectUsageRepository.class);
	private final UsageFlushService flushService = new UsageFlushService(counters, repository, CLOCK);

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

		assertThat(counters.pending(projectId)).isEqualTo(new UsageTotals(16000, 80000, 8000, 8000, 0));
		assertThat(counters.drain().get(projectId)).isEqualTo(new UsageTotals(16000, 80000, 8000, 8000, 0));
		assertThat(counters.drain()).isEmpty();
	}

	@Test
	void flushWritesDeltasForTheUtcDayAndResetsCounters() {
		UUID projectId = UUID.randomUUID();
		counters.recordBatch(projectId, 100);
		counters.recordEvents(projectId, 3, 1);

		flushService.flush();

		verify(repository).add(projectId, LocalDate.of(2026, 3, 4), 3, 100, 1, 1, 0);
		assertThat(counters.pending(projectId)).isEqualTo(new UsageTotals(0, 0, 0, 0, 0));
	}

	@Test
	void failedFlushKeepsTheDeltasForTheNextFlush() {
		UUID failing = UUID.randomUUID();
		UUID healthy = UUID.randomUUID();
		counters.recordBatch(failing, 50);
		counters.recordEvents(failing, 2, 0);
		counters.recordBatch(healthy, 10);
		doThrow(new IllegalStateException("database down")).when(repository).add(eq(failing), any(), anyLong(),
			anyLong(), anyLong(), anyLong(), anyLong());
		doNothing().when(repository).add(eq(healthy), any(), anyLong(), anyLong(), anyLong(), anyLong(), anyLong());

		flushService.flush();
		assertThat(counters.pending(failing)).isEqualTo(new UsageTotals(2, 50, 1, 0, 0));
		assertThat(counters.pending(healthy)).isEqualTo(new UsageTotals(0, 0, 0, 0, 0));

		counters.recordEvents(failing, 1, 0);
		assertThat(counters.pending(failing)).isEqualTo(new UsageTotals(3, 50, 1, 0, 0));
	}
}
