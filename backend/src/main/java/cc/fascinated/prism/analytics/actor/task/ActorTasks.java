package cc.fascinated.prism.analytics.actor.task;

import cc.fascinated.prism.analytics.actor.service.ActorBuildService;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that publishes actor kinds. Each run publishes a bounded batch of kinds, so one run
 * stays short. The wait is fixed after each run, and db-scheduler runs the task on one instance at a time, which keeps
 * two publications of a kind from overlapping.
 * The task is only registered while {@code prism.actor-build.enabled} is true (the default).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "prism.actor-build", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ActorTasks {

	/** The wait between the end of one build run and the start of the next. */
	static final Duration RUN_INTERVAL = Duration.ofSeconds(30);

	@Bean
	public RecurringTask<Void> actorBuildTask(ActorBuildService buildService) {
		return Tasks.recurring("actor-build", Schedules.fixedDelay(RUN_INTERVAL))
			.execute((instance, context) -> buildService.runBatch(ActorBuildService.KINDS_PER_RUN));
	}
}
