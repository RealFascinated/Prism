package cc.fascinated.prism.common.security;

import cc.fascinated.prism.ingest.config.IngestCorsConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Minimal HTTP security for the bootstrap: liveness and readiness endpoints and the key-authenticated ingest
 * endpoint are public and everything else requires authentication. Replaced by the real auth model in Phase 2.
 */
@Configuration
public class SecurityConfiguration {

	private final IngestCorsConfiguration ingestCorsConfiguration;

	public SecurityConfiguration(IngestCorsConfiguration ingestCorsConfiguration) {
		this.ingestCorsConfiguration = ingestCorsConfiguration;
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) {
		http.authorizeHttpRequests((requests) -> requests
			.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
			.requestMatchers("/api/v1/ingest", "/api/v3/api-docs").permitAll()
			.anyRequest().authenticated());
		http.httpBasic(Customizer.withDefaults());
		// Ingest authenticates with its own API key and carries no session, so it needs no CSRF token; CORS for it
		// is decided per origin from the PUBLIC keys' allowlists.
		http.csrf((csrf) -> csrf.ignoringRequestMatchers("/api/v1/ingest"));
		http.cors((cors) -> cors.configurationSource(ingestCorsConfiguration));
		return http.build();
	}
}
