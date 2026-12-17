package cc.fascinated.prism.analytics.game.minecraft.server.task;

import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerDeletionService;
import com.github.kagkarlsson.scheduler.task.CompletionHandler;
import com.github.kagkarlsson.scheduler.task.FailureHandler;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import com.github.kagkarlsson.scheduler.task.helper.CustomTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.io.Serializable;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The db-scheduler task that deletes one Minecraft server's data. The task instance ID is the deletion's job ID, which the
 * server row stores, so only the job that owns the deletion can advance it. A failed run is retried from the stored
 * progress.
 */
@Configuration(proxyBeanMethods = false)
public class MinecraftServerDeletionTasks {

	/** Deletes a server's events and metrics. Instance id: the deletion's job id. */
	public static final TaskDescriptor<Job> DELETE_SERVER = TaskDescriptor.of("delete-minecraft-server", Job.class);

	private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

	/**
	 * The server a deletion job works on.
	 *
	 * @param projectId the project the server belongs to
	 * @param serverId the server's ID
	 */
	public record Job(UUID projectId, UUID serverId) implements Serializable {
	}

	@Bean
	public CustomTask<Job> deleteMinecraftServerTask(MinecraftServerDeletionService deletionService) {
		return Tasks.custom(DELETE_SERVER).onFailure(new FailureHandler.OnFailureRetryLater<>(RETRY_DELAY))
			.execute((instance, context) -> {
				Job job = instance.getData();
				Optional<Duration> wait = deletionService.run(job.projectId(), job.serverId(),
					UUID.fromString(instance.getId()));
				if (wait.isPresent()) {
					return new CompletionHandler.OnCompleteReschedule<>(Schedules.fixedDelay(wait.get()));
				}
				return new CompletionHandler.OnCompleteRemove<>();
			});
	}
}
