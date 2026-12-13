package cc.fascinated.prism.analytics.ingest.config;

import cc.fascinated.prism.common.web.ApiPaths;
import cc.fascinated.prism.identity.apikey.repository.ApiKeyRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.CorsUtils;

/**
 * CORS for the ingest endpoint only. A preflight carries no key, so it is answered only for origins on the allowlist
 * of at least one live PUBLIC key. The actual request is not looked up again: authentication already checks the
 * origin against the allowlist of the key it carries, so the database is queried once per preflight, not per event
 * batch.
 */
@Component
public class IngestCorsConfiguration implements CorsConfigurationSource {

	private final ApiKeyRepository apiKeyRepository;

	public IngestCorsConfiguration(ApiKeyRepository apiKeyRepository) {
		this.apiKeyRepository = apiKeyRepository;
	}

	/**
	 * Resolves the CORS policy of a request.
	 *
	 * @param request the incoming request
	 * @return a policy allowing exactly the request's origin, or {@code null} (no CORS) for other paths and
	 *         preflights from origins no PUBLIC key allows
	 */
	@Override
	public CorsConfiguration getCorsConfiguration(HttpServletRequest request) {
		String origin = request.getHeader("Origin");
		if (origin == null || !ApiPaths.INGEST.equals(request.getRequestURI())) {
			return null;
		}
		if (CorsUtils.isPreFlightRequest(request) && !apiKeyRepository.existsLivePublicKeyForOrigin(origin)) {
			return null;
		}
		CorsConfiguration configuration = new CorsConfiguration();
		configuration.setAllowedOrigins(List.of(origin));
		configuration.setAllowedMethods(List.of("POST"));
		configuration.setAllowedHeaders(List.of("Content-Type", "Content-Encoding", "Authorization"));
		configuration.setAllowCredentials(false);
		configuration.setMaxAge(3600L);
		return configuration;
	}
}
