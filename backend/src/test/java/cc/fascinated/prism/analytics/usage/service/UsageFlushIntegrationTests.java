package cc.fascinated.prism.analytics.usage.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.usage.repository.ProjectUsageRepository;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class UsageFlushIntegrationTests extends IntegrationTestBase {

	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-04T12:00:00Z"), ZoneOffset.UTC);
	private static final LocalDate DAY = LocalDate.of(2026, 3, 4);

	@Autowired
	private ProjectUsageRepository repository;

	@Test
	void flushWritesAllProjectsAccumulatesAndSkipsDeletedProjects() {
		UUID first = ProjectFixtures.seedProject(jdbcTemplate, 30, false);
		UUID second = ProjectFixtures.seedProject(jdbcTemplate, 30, false);
		UUID deleted = UUID.randomUUID();
		UsageCounters counters = new UsageCounters();
		UsageFlushService service = new UsageFlushService(counters, repository, CLOCK);
		counters.recordBatch(first, 10);
		counters.recordEvents(first, 2, 0);
		counters.recordMetrics(first, 5);
		counters.recordBatch(second, 20);
		counters.recordEvents(second, 4, 1);

		service.flush();

		assertThat(usage(first)).isEqualTo(new long[] {2, 10, 1, 0, 5});
		assertThat(usage(second)).isEqualTo(new long[] {4, 20, 1, 1, 0});
		counters.recordEvents(first, 1, 0);
		service.flush();
		assertThat(usage(first)).isEqualTo(new long[] {3, 10, 1, 0, 5});
		counters.recordBatch(deleted, 99);
		service.flush();
		assertThat(usage(first)).isEqualTo(new long[] {3, 10, 1, 0, 5});
		assertThat(counters.drain()).isEmpty();
	}

	private long[] usage(UUID projectId) {
		return jdbcTemplate.queryForObject("SELECT events, raw_bytes, batches, rejected_events, metrics "
			+ "FROM project_usage WHERE project_id = ? AND day = ?", (resultSet, rowNumber) -> new long[] {
				resultSet.getLong("events"), resultSet.getLong("raw_bytes"), resultSet.getLong("batches"),
				resultSet.getLong("rejected_events"), resultSet.getLong("metrics") }, projectId, DAY);
	}
}
