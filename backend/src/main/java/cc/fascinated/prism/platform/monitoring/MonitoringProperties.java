package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.tenancy.project.model.ProjectRetention;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of Prism's self-monitoring, bound from {@code prism.metrics}.
 *
 * @param publishInterval period between snapshots of the meters; snapshots run and are timestamped on multiples of it
 *                        since the epoch; at least one second
 * @param slowInterval period between the expensive ClickHouse aggregates over the events table (properties per event,
 *                     projects, event types, last 24 hours); between runs the last values are published again; at least
 *                     one second
 * @param internal the internal project that receives the snapshots
 */
@Validated
@ConfigurationProperties("prism.metrics")
public record MonitoringProperties(
	@NotNull @DurationMin(seconds = 1) @DefaultValue("30s") Duration publishInterval,
	@NotNull @DurationMin(seconds = 1) @DefaultValue("5m") Duration slowInterval,
	@Valid @NotNull @DefaultValue Internal internal) {

	/**
	 * @param enabled whether the internal project, its dashboard and the publisher exist; turning it off stops new
	 *                snapshots but keeps what was stored
	 * @param retentionDays days to keep metric events, set when the internal project is created
	 */
	public record Internal(
		@DefaultValue("true") boolean enabled,
		@Min(ProjectRetention.MIN_DAYS) @Max(ProjectRetention.MAX_DAYS) @DefaultValue("30") int retentionDays) {
	}
}
