package cc.fascinated.prism.analytics.usage.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of the project usage counters, bound from {@code prism.metrics}.
 *
 * @param flushInterval pause between the end of one flush of the in-memory counters to Postgres and the start of the
 *                      next; at least one second
 */
@Validated
@ConfigurationProperties("prism.metrics")
public record UsageProperties(@NotNull @DurationMin(seconds = 1) @DefaultValue("30s") Duration flushInterval) {
}
