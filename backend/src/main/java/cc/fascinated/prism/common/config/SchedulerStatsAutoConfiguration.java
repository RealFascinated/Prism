package cc.fascinated.prism.common.config;

import com.github.kagkarlsson.scheduler.stats.MicrometerStatsRegistry;
import com.github.kagkarlsson.scheduler.stats.StatsRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import com.github.kagkarlsson.scheduler.task.Task;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Feeds db-scheduler's task completions and durations into Micrometer. The starter registers this itself, but guarded
 * by Boot 3 class names that Boot 4 moved, so it never applies; without a bean it falls back to a no-op registry. This
 * runs before {@link SchedulerAutoConfiguration} so that fallback sees the bean. Every task's meters are registered
 * up front, so they exist from startup rather than appearing only once a task has completed on this instance.
 */
@AutoConfiguration(before = SchedulerAutoConfiguration.class)
public class SchedulerStatsAutoConfiguration {

	@Bean
	public StatsRegistry statsRegistry(MeterRegistry meterRegistry, ObjectProvider<Task<?>> tasks) {
		return new MicrometerStatsRegistry(meterRegistry, tasks.orderedStream().collect(Collectors.toList()));
	}
}
