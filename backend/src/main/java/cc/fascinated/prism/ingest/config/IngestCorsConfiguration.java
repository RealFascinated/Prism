package cc.fascinated.prism.ingest.config;

import cc.fascinated.prism.apikey.repository.ApiKeyRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

/**
 * CORS for the ingest endpoint only, and only for origins on the allowlist of at least one live PUBLIC key. The
 * per-key origin check itself happens during authentication; this layer answers preflights, which carry no key.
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
	 *         origins no PUBLIC key allows
	 */
	@Override
	public CorsConfiguration getCorsConfiguration(HttpServletRequest request) {
		String origin = request.getHeader("Origin");
		if (origin == null || !"/api/v1/ingest".equals(request.getRequestURI())) {
			return null;
		}
		if (!apiKeyRepository.existsLivePublicKeyForOrigin(origin)) {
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
