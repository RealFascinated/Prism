package cc.fascinated.prism.analytics.dashboard.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Dashboard settings, bound from {@code prism.dashboard}.
 *
 * @param maxRevisions how many of the newest revisions are kept per dashboard; older ones are deleted when a new one
 * is saved
 */
@ConfigurationProperties("prism.dashboard")
public record DashboardProperties(
	@DefaultValue("50") int maxRevisions) {
}
