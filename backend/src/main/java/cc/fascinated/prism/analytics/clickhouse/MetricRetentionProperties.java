package cc.fascinated.prism.analytics.clickhouse;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * How long raw metric data is kept, bound from {@code prism.metrics}.
 *
 * @param rawRetentionDays         days the raw samples and buckets are kept; applied to the tables on startup
 * @param fiveMinuteRetentionDays  days the 5 minute rollups are kept
 * @param hourlyRetentionDays      days the hourly rollups and the series labels are kept; the daily rollups are kept forever
 */
@Validated
@ConfigurationProperties("prism.metrics")
public record MetricRetentionProperties(@Min(1) @DefaultValue("14") int rawRetentionDays,
	@Min(1) @DefaultValue("90") int fiveMinuteRetentionDays, @Min(1) @DefaultValue("400") int hourlyRetentionDays) {
}
