package cc.fascinated.prism.tenancy.project.task;

import cc.fascinated.prism.tenancy.project.service.ProjectCleanupService;
import com.github.kagkarlsson.scheduler.task.FailureHandler;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import java.time.Duration;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The persistent one-off db-scheduler tasks of a project. The task data is the project id; every task is idempotent
 * and retried every minute until it succeeds.
 */
@Configuration(proxyBeanMethods = false)
public class ProjectTasks {

	/** Deletes a project's events, then the project. Instance id: the project id. */
	public static final TaskDescriptor<UUID> DELETE_PROJECT = TaskDescriptor.of("delete-project", UUID.class);

	/** Removes a project's stored data and definitions, keeping the project. Instance id: the project id. */
	public static final TaskDescriptor<UUID> WIPE_PROJECT_DATA = TaskDescriptor.of("wipe-project-data", UUID.class);

	/** Applies the project's current retention to its stored events. Instance id: random, one per change. */
	public static final TaskDescriptor<UUID> UPDATE_RETENTION = TaskDescriptor.of("update-retention", UUID.class);

	private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

	@Bean
	public OneTimeTask<UUID> deleteProjectTask(ProjectCleanupService cleanupService) {
		return Tasks.oneTime(DELETE_PROJECT).onFailure(new FailureHandler.OnFailureRetryLater<>(RETRY_DELAY))
			.execute((instance, context) -> cleanupService.deleteProject(instance.getData()));
	}

	@Bean
	public OneTimeTask<UUID> wipeProjectDataTask(ProjectCleanupService cleanupService) {
		return Tasks.oneTime(WIPE_PROJECT_DATA).onFailure(new FailureHandler.OnFailureRetryLater<>(RETRY_DELAY))
			.execute((instance, context) -> cleanupService.wipeProjectData(instance.getData()));
	}

	@Bean
	public OneTimeTask<UUID> updateRetentionTask(ProjectCleanupService cleanupService) {
		return Tasks.oneTime(UPDATE_RETENTION).onFailure(new FailureHandler.OnFailureRetryLater<>(RETRY_DELAY))
			.execute((instance, context) -> cleanupService.applyRetention(instance.getData()));
	}
}
