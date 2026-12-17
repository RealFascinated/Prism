package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.game.minecraft.server.task.MinecraftServerDeletionTasks;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Queues the deletion job once the request has committed. It lives outside {@link MinecraftServerService} because the
 * scheduler depends on every task bean, and the server service is a dependency of one of them.
 */
@Component
public class MinecraftServerDeletionScheduler {

	private final SchedulerClient schedulerClient;

	public MinecraftServerDeletionScheduler(SchedulerClient schedulerClient) {
		this.schedulerClient = schedulerClient;
	}

	/**
	 * Queues the job for a deletion, due when the ingest drain window closes: the job has nothing to do before then, so
	 * a run that starts earlier would only wait and reschedule itself. A job already queued under the same ID is kept, so
	 * a repeated request can safely queue it again if the first attempt failed after the request committed.
	 *
	 * @param projectId the project the server belongs to
	 * @param serverId the server being deleted
	 * @param jobId the deletion's job ID
	 * @param requestedAt the time the deletion was requested
	 */
	public void schedule(UUID projectId, UUID serverId, UUID jobId, Instant requestedAt) {
		Instant drainedAt = requestedAt.plus(MinecraftServerDeletionService.INGEST_DRAIN_WINDOW);
		schedulerClient.scheduleIfNotExists(MinecraftServerDeletionTasks.DELETE_SERVER.instance(jobId.toString())
			.data(new MinecraftServerDeletionTasks.Job(projectId, serverId)).build(), drainedAt);
	}
}
