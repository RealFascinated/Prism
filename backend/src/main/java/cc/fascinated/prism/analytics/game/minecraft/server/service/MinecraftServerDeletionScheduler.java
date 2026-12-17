package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.game.minecraft.server.task.MinecraftServerDeletionTasks;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Queues the deletion job once the request has committed. It lives outside {@link MinecraftServerService} because the
 * scheduler depends on every task bean, and the server service is a dependency of one of them.
 */
@Component
public class MinecraftServerDeletionScheduler {

	private final SchedulerClient schedulerClient;
	private final Clock clock;

	public MinecraftServerDeletionScheduler(SchedulerClient schedulerClient, Clock clock) {
		this.schedulerClient = schedulerClient;
		this.clock = clock;
	}

	/**
	 * Queues the job for a deletion. A job already queued under the same ID is kept, so a repeated request can safely
	 * queue it again if the first attempt failed after the request committed.
	 *
	 * @param projectId the project the server belongs to
	 * @param serverId the server being deleted
	 * @param jobId the deletion's job ID
	 */
	public void schedule(UUID projectId, UUID serverId, UUID jobId) {
		schedulerClient.scheduleIfNotExists(MinecraftServerDeletionTasks.DELETE_SERVER.instance(jobId.toString())
			.data(new MinecraftServerDeletionTasks.Job(projectId, serverId)).build(), clock.instant());
	}
}
