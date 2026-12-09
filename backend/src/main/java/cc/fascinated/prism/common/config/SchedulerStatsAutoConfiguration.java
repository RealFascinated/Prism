package cc.fascinated.prism.common.config;

import com.github.kagkarlsson.scheduler.stats.MicrometerStatsRegistry;
import com.github.kagkarlsson.scheduler.stats.StatsRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Feeds db-scheduler's task completions and durations into Micrometer. The starter registers this itself, but guarded
 * by Boot 3 class names that Boot 4 moved, so it never applies; without a bean it falls back to a no-op registry. This
 * runs before {@link SchedulerAutoConfiguration} so that fallback sees the bean. The task list is left empty so the
 * bean does not depend on every task; each task's meters appear when it first completes.
 */
@AutoConfiguration(before = SchedulerAutoConfiguration.class)
public class SchedulerStatsAutoConfiguration {

	@Bean
	public StatsRegistry statsRegistry(MeterRegistry meterRegistry) {
		return new MicrometerStatsRegistry(meterRegistry, List.of());
	}
}
