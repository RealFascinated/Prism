package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class UsageFlushServiceTests {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-04T23:59:59Z"), ZoneOffset.UTC);
	private static final LocalDate DAY = LocalDate.of(2026, 3, 4);

	private final UsageCounters counters = new UsageCounters();
	private final ProjectUsageRepository repository = mock(ProjectUsageRepository.class);
	private final UsageFlushService flushService = new UsageFlushService(counters, repository, CLOCK);

	@Test
	void failedBatchKeepsTheDeltasForTheNextFlush() {
		UUID failing = UUID.randomUUID();
		UUID healthy = UUID.randomUUID();
		counters.recordBatch(failing, 50);
		counters.recordEvents(failing, 2, 0);
		counters.recordBatch(healthy, 10);
		doThrow(new IllegalStateException("database down")).doNothing().when(repository).addAll(eq(DAY), any(), any(),
			any(), any(), any(), any());

		flushService.flush();
		ArgumentCaptor<UUID[]> projectIds = ArgumentCaptor.forClass(UUID[].class);
		ArgumentCaptor<long[]> events = ArgumentCaptor.forClass(long[].class);
		ArgumentCaptor<long[]> rawBytes = ArgumentCaptor.forClass(long[].class);
		ArgumentCaptor<long[]> batches = ArgumentCaptor.forClass(long[].class);
		verify(repository).addAll(eq(DAY), projectIds.capture(), events.capture(), rawBytes.capture(), batches.capture(),
			any(), any());
		assertThat(projectIds.getValue()).containsExactlyInAnyOrder(failing, healthy);
		assertThat(events.getValue()).containsExactlyInAnyOrder(2L, 0L);
		assertThat(rawBytes.getValue()).containsExactlyInAnyOrder(50L, 10L);
		assertThat(batches.getValue()).containsExactlyInAnyOrder(1L, 1L);

		counters.recordEvents(failing, 1, 0);
		flushService.flush();
		verify(repository, times(2)).addAll(eq(DAY), projectIds.capture(), events.capture(), rawBytes.capture(),
			batches.capture(), any(), any());
		assertThat(projectIds.getValue()).containsExactlyInAnyOrder(failing, healthy);
		assertThat(events.getValue()).containsExactlyInAnyOrder(3L, 0L);
		assertThat(rawBytes.getValue()).containsExactlyInAnyOrder(50L, 10L);
		assertThat(counters.drain()).isEmpty();
	}
}
