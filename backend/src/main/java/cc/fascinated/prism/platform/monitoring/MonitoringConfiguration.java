package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.common.time.AlignedSchedule;
import cc.fascinated.prism.platform.monitoring.collector.HistogramMeterRegistry;
import cc.fascinated.prism.platform.monitoring.collector.InternalMetricsPublisher;
import cc.fascinated.prism.platform.monitoring.collector.MeterSpecs;
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the settings and the recurring db-scheduler task that publishes Prism's own metrics. db-scheduler runs
 * the task on one instance at a time; the meters live in that instance's memory, so like the usage counters this
 * assumes a single API instance.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MonitoringProperties.class)
public class MonitoringConfiguration {

	/**
	 * Joins Boot's composite registry, so the timers that Prism publishes as histograms record every observation.
	 */
	@Bean
	public HistogramMeterRegistry histogramMeterRegistry() {
		return new HistogramMeterRegistry(MeterSpecs.TIMER_NAMES);
	}

	@Bean
	@ConditionalOnProperty(prefix = "prism.metrics.internal", name = "enabled", havingValue = "true",
		matchIfMissing = true)
	public RecurringTask<Void> publishMetricsTask(InternalMetricsPublisher publisher, MonitoringProperties properties) {
		return Tasks.recurring("publish-metrics", new AlignedSchedule(properties.publishInterval()))
			.execute((instance, context) -> publisher.publish());
	}
}
