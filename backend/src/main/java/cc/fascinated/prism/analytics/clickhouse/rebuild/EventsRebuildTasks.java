package cc.fascinated.prism.analytics.clickhouse.rebuild;

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler task that drives the {@code events} rebuild. Each run does units of work until the rebuild
 * waits or is finished. Every instance may run it: a unit does nothing unless its instance holds the rebuild lock, so only
 * one copy of the rebuild works at a time even when db-scheduler hands the task to another instance after a stall. A
 * failed unit throws, so db-scheduler runs it again after the same wait and the rebuild continues where its persisted
 * state says. The task is only registered while {@code prism.clickhouse.events-rebuild.enabled} is true (the default).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "prism.clickhouse.events-rebuild", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EventsRebuildTasks {

	static final Duration RUN_INTERVAL = Duration.ofSeconds(30);

	@Bean
	public RecurringTask<Void> eventsRebuildTask(EventsRebuildService rebuildService) {
		return Tasks.recurring("events-rebuild", Schedules.fixedDelay(RUN_INTERVAL)).execute((instance, context) -> {
			boolean moreWork = true;
			while (moreWork && !Thread.currentThread().isInterrupted()) {
				moreWork = rebuildService.runNextUnit();
			}
		});
	}
}
