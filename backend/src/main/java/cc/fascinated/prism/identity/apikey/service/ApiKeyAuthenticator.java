package cc.fascinated.prism.identity.apikey.service;

import cc.fascinated.prism.identity.apikey.config.ApiKeyProperties;
import cc.fascinated.prism.analytics.clickhouse.rebuild.EventsRebuildGate;
import cc.fascinated.prism.identity.apikey.model.ActiveApiKey;
import cc.fascinated.prism.identity.apikey.model.ApiKeyPrincipal;
import cc.fascinated.prism.identity.apikey.repository.ApiKeyRepository;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Resolves an API key to its project by looking up {@code sha256(key)} in Postgres on every request (no cache, so a
 * revoked key or archived project takes effect at once). The lookup is one statement outside any transaction; only the
 * throttled {@code last_used_at} stamp writes.
 */
@Component
public class ApiKeyAuthenticator {

	private final ApiKeyRepository apiKeyRepository;
	private final ApiKeyProperties properties;
	private final Clock clock;

	public ApiKeyAuthenticator(ApiKeyRepository apiKeyRepository, ApiKeyProperties properties, Clock clock) {
		this.apiKeyRepository = apiKeyRepository;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Authenticates a key and records its use at most once per configured interval.
	 *
	 * @param key           the raw API key
	 * @param keyFromBody   whether the key came from the request body rather than the Authorization header
	 * @param origin        value of the {@code Origin} request header, or {@code null}; PUBLIC keys are
	 *                      rejected without an allowed origin
	 * @throws ApiException 401 {@code invalid_key} for unknown, revoked, misplaced or origin-mismatched keys,
	 *                         403 {@code project_archived} when the project is archived,
	 *                         503 {@code ingest_paused} while the events table is swapped
	 */
	public ApiKeyPrincipal authenticate(String key, boolean keyFromBody, String origin) {
		if (key == null || key.isBlank()) {
			throw invalidKey();
		}
		ActiveApiKey apiKey = apiKeyRepository.findActiveByKeyHash(HashUtils.sha256(key)).orElseThrow(
			ApiKeyAuthenticator::invalidKey);
		ApiKeyPrincipal principal = new ApiKeyPrincipal(apiKey.id(), apiKey.projectId(), apiKey.kind(),
			List.copyOf(apiKey.allowedOrigins()), apiKey.retentionDays(), apiKey.projectType());
		if (keyFromBody && !principal.isPublic()) {
			throw invalidKey();
		}
		if (principal.isPublic() && (origin == null || !principal.allowedOrigins().contains(origin))) {
			throw invalidKey();
		}
		if (apiKey.projectArchivedAt() != null) {
			throw new ApiException(HttpStatus.FORBIDDEN, "project_archived",
				"The project is archived and no longer accepts events");
		}
		if (apiKey.ingestPaused()) {
			throw EventsRebuildGate.ingestPaused();
		}
		Instant now = clock.instant();
		Instant staleBefore = now.minus(properties.lastUsedInterval());
		if (apiKey.lastUsedAt() == null || apiKey.lastUsedAt().isBefore(staleBefore)) {
			apiKeyRepository.touchLastUsed(principal.keyId(), now, staleBefore);
		}
		return principal;
	}

	private static ApiException invalidKey() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_key", "The API key is not valid for this request");
	}
}
