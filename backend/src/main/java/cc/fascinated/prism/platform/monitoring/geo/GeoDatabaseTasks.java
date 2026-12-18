package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.geo.CountryDatabase;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The recurring db-scheduler tasks that keep the country database current. The refresh checks the published checksum
 * daily and downloads only when it changed, so a failed or key-missing run retries the next day; the reload runs every
 * few minutes so every instance picks up a file another instance has replaced.
 */
@Configuration(proxyBeanMethods = false)
public class GeoDatabaseTasks {

	/** Time between version checks of the published database. */
	private static final Duration REFRESH_INTERVAL = Duration.ofDays(1);
	/** Time between checks of the shared file for a replacement made by another instance. */
	private static final Duration RELOAD_INTERVAL = Duration.ofMinutes(5);

	@Bean
	public RecurringTask<Void> refreshGeoDatabaseTask(GeoDatabaseUpdater updater) {
		return Tasks.recurring("refresh-geo-database", Schedules.fixedDelay(REFRESH_INTERVAL))
			.execute((instance, context) -> updater.refresh());
	}

	@Bean
	public RecurringTask<Void> reloadGeoDatabaseTask(CountryDatabase database) {
		return Tasks.recurring("reload-geo-database", Schedules.fixedDelay(RELOAD_INTERVAL))
			.execute((instance, context) -> database.reloadIfChanged());
	}
}
