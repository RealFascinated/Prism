package cc.fascinated.prism.analytics.usage.task;

import cc.fascinated.prism.analytics.usage.config.UsageProperties;
import cc.fascinated.prism.analytics.usage.service.UsageFlushService;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that flushes the usage counters. The counters live in the memory of the instance
 * that took the ingest requests and db-scheduler runs the task on one instance at a time, so this assumes a single
 * API instance.
 */
@Configuration(proxyBeanMethods = false)
public class UsageTasks {

	@Bean
	public RecurringTask<Void> flushUsageTask(UsageFlushService flushService, UsageProperties properties) {
		return Tasks.recurring("flush-usage", Schedules.fixedDelay(properties.flushInterval()))
			.execute((instance, context) -> flushService.flush());
	}
}
