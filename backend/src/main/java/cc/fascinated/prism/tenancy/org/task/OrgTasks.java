package cc.fascinated.prism.tenancy.org.task;

import cc.fascinated.prism.tenancy.org.service.OrgCleanupService;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.FailureHandler;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import com.github.kagkarlsson.scheduler.task.helper.CustomTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.time.Duration;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The persistent db-scheduler task of an org deletion. The task data is the org id.
 */
@Configuration(proxyBeanMethods = false)
public class OrgTasks {

	/** Removes the org once the {@code delete-project} tasks of all its projects are done. Instance id: the org id. */
	public static final TaskDescriptor<UUID> DELETE_ORG = TaskDescriptor.of("delete-org", UUID.class);

	private static final Duration RECHECK_DELAY = Duration.ofSeconds(5);
	private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

	@Bean
	public CustomTask<UUID> deleteOrgTask(OrgCleanupService cleanupService) {
		return Tasks.custom(DELETE_ORG).onFailure(new FailureHandler.OnFailureRetryLater<>(RETRY_DELAY))
			.execute((instance, context) -> {
				if (cleanupService.deleteOrgIfEmpty(instance.getData())) {
					return new CompletionHandler.OnCompleteRemove<>();
				}
				return new CompletionHandler.OnCompleteReschedule<>(Schedules.fixedDelay(RECHECK_DELAY));
			});
	}
}
