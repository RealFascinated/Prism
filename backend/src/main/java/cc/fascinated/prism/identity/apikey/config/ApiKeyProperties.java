package cc.fascinated.prism.identity.apikey.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * API key settings, bound from {@code prism.api-key}.
 *
 * @param lastUsedInterval minimum time between two {@code api_keys.last_used_at} writes for one key
 */
@ConfigurationProperties("prism.api-key")
public record ApiKeyProperties(@DefaultValue("5m") Duration lastUsedInterval) {
}
