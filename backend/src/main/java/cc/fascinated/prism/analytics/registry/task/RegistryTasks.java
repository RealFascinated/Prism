package cc.fascinated.prism.analytics.registry.task;

import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that keeps the event and property registry up to date. It waits a fixed time
 * after each run, so runs never overlap, and db-scheduler makes sure only one instance runs it at a time.
 */
@Configuration(proxyBeanMethods = false)
public class RegistryTasks {

	@Bean
	public RecurringTask<Void> refreshRegistryTask(PropertyRegistryService registryService,
		RegistryProperties properties) {
		return Tasks.recurring("refresh-registry", Schedules.fixedDelay(properties.refreshInterval()))
			.execute((instance, context) -> registryService.refreshAll());
	}
}
