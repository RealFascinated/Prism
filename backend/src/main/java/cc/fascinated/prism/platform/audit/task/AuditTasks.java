package cc.fascinated.prism.platform.audit.task;

import cc.fascinated.prism.platform.audit.config.AuditProperties;
import cc.fascinated.prism.platform.audit.service.AuditService;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that deletes audit events older than the configured retention. It waits a fixed
 * time after each run, so runs never overlap.
 */
@Configuration(proxyBeanMethods = false)
public class AuditTasks {

	@Bean
	public RecurringTask<Void> purgeAuditEventsTask(AuditService auditService, AuditProperties properties) {
		return Tasks.recurring("purge-audit-events", Schedules.fixedDelay(properties.purgeInterval()))
			.execute((instance, context) -> auditService.purgeExpired());
	}
}
