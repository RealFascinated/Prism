package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UsageFlushServiceTests {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-04T23:59:59Z"), ZoneOffset.UTC);

	private final UsageCounters counters = new UsageCounters();
	private final ProjectUsageRepository repository = mock(ProjectUsageRepository.class);
	private final UsageFlushService flushService = new UsageFlushService(counters, repository, CLOCK);

	@Test
	void flushWritesDeltasForTheUtcDayAndResetsCounters() {
		UUID projectId = UUID.randomUUID();
		counters.recordBatch(projectId, 100);
		counters.recordEvents(projectId, 3, 1);

		flushService.flush();

		verify(repository).add(projectId, LocalDate.of(2026, 3, 4), 3, 100, 1, 1, 0);
		assertThat(counters.drain()).isEmpty();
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

		flushService.flush();
		verify(repository).add(failing, LocalDate.of(2026, 3, 4), 2, 50, 1, 0, 0);
		verify(repository).add(healthy, LocalDate.of(2026, 3, 4), 0, 10, 1, 0, 0);

		counters.recordEvents(failing, 1, 0);
		flushService.flush();
		verify(repository).add(failing, LocalDate.of(2026, 3, 4), 3, 50, 1, 0, 0);
	}
}
