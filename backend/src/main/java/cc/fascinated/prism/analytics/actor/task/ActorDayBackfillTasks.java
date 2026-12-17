package cc.fascinated.prism.analytics.actor.task;

import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that backfills {@code actor_day} one unit per run. It waits a fixed time after each
 * run, so units never overlap, and db-scheduler runs it on one instance at a time. A failed unit throws, so db-scheduler
 * reruns it after the same wait.
 */
@Configuration(proxyBeanMethods = false)
public class ActorDayBackfillTasks {

	/** The wait between the end of one unit and the start of the next. */
	static final Duration RUN_INTERVAL = Duration.ofSeconds(30);

	@Bean
	public RecurringTask<Void> actorDayBackfillTask(ActorDayBackfillService backfillService,
		ActorKindService actorKindService) {
		return Tasks.recurring("actor-day-backfill", Schedules.fixedDelay(RUN_INTERVAL))
			.execute((instance, context) -> backfillService.runNextUnit(actorKindService.backfillTargets(),
				LocalDate.now(ZoneOffset.UTC)));
	}
}
