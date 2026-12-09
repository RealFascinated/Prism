package cc.fascinated.prism.platform.audit.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Audit log settings, bound from {@code prism.audit}.
 *
 * @param retention       how long events are kept; older ones are purged by a recurring task
 * @param purgeInterval   pause between the end of one purge and the start of the next
 * @param defaultLimit    events a list request returns when the caller gives no limit
 * @param maxLimit        most events a caller may ask for in one page
 * @param maxPrefixLength longest accepted action prefix in characters
 */
@ConfigurationProperties("prism.audit")
public record AuditProperties(
	@DefaultValue("365d") Duration retention,
	@DefaultValue("1h") Duration purgeInterval,
	@DefaultValue("50") int defaultLimit,
	@DefaultValue("200") int maxLimit,
	@DefaultValue("64") int maxPrefixLength) {
}
