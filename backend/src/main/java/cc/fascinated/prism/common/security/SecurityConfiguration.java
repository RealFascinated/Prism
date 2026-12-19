package cc.fascinated.prism.common.security;

import cc.fascinated.prism.common.web.ApiPaths;
import cc.fascinated.prism.identity.auth.config.AbsoluteSessionTimeoutFilter;
import cc.fascinated.prism.identity.auth.config.AuthProperties;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.observation.SecurityObservationSettings;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.cors.CorsConfigurationSource;

/**
 * HTTP security: session authentication for the whole API, with CSRF protection in the single-page-app style (a
 * readable {@code XSRF-TOKEN} cookie echoed in {@code X-XSRF-TOKEN}). The public endpoints are declared in the
 * request matchers of the filter chain.
 */
@Configuration
public class SecurityConfiguration {

	private final CorsConfigurationSource ingestCorsConfiguration;

	public SecurityConfiguration(CorsConfigurationSource ingestCorsConfiguration) {
		this.ingestCorsConfiguration = ingestCorsConfiguration;
	}

	/**
	 * The CSRF token store, shared with the login flow, which rotates the token when a session starts.
	 *
	 * @param authProperties supplies whether the cookie is marked secure
	 * @return a repository for the script-readable {@code XSRF-TOKEN} cookie
	 */
	@Bean
	CookieCsrfTokenRepository csrfTokenRepository(AuthProperties authProperties) {
		CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
		csrfTokenRepository.setCookieCustomizer((cookie) -> cookie.secure(authProperties.cookieSecure()).sameSite("Lax"));
		return csrfTokenRepository;
	}

	/**
	 * Turns off Spring Security's own observations. Each of the 15 filters, the authorisation check and the request
	 * would otherwise start an observation with events and timers per request, around 13% of the CPU of a small
	 * query, and none of those meters is read: the request timer comes from the servlet observation.
	 *
	 * @return settings that observe nothing
	 */
	@Bean
	SecurityObservationSettings securityObservationSettings() {
		return SecurityObservationSettings.noObservations();
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, AuthProperties authProperties,
		CookieCsrfTokenRepository csrfTokenRepository, ProblemSecurityHandler problemSecurityHandler, Clock clock) {
		http.authorizeHttpRequests((requests) -> requests
			.requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
			.requestMatchers(ApiPaths.INGEST, ApiPaths.API_DOCS).permitAll()
			// The registration route authenticates its secret key itself, so it needs no session.
			.requestMatchers(ApiPaths.SERVER_REGISTRATION).permitAll()
			// The MCP filter authenticates bearer tokens itself, so the session chain must not require a session here.
			.requestMatchers(ApiPaths.MCP, ApiPaths.MCP + "/**").permitAll()
			.requestMatchers("/api/v1/plugins/minecraft/update").permitAll()
			.requestMatchers("/api/v1/setup/status", "/api/v1/setup", "/api/v1/auth/login",
				"/api/v1/auth/login/2fa").permitAll()
			.requestMatchers("/api/v1/auth/verify-email", "/api/v1/auth/resend-verification",
				"/api/v1/auth/forgot-password", "/api/v1/auth/reset-password", "/api/v1/auth/accept-invite").permitAll()
			.anyRequest().authenticated());
		// A JSON API has no page to return to after login; the default cache would create an anonymous session on
		// every 401 just to remember the request.
		http.requestCache((cache) -> cache.disable());
		// Nothing reads the servlet security API (getUserPrincipal, isUserInRole) and logout is handled by
		// SessionManager, so these two filters would only add a request wrapper and a matcher to every request.
		http.servletApi((servletApi) -> servletApi.disable());
		http.logout((logout) -> logout.disable());
		http.exceptionHandling((handling) -> handling
			.authenticationEntryPoint(problemSecurityHandler).accessDeniedHandler(problemSecurityHandler));
		// The token is only ever read from a header or the cookie, never rendered into a page, so the BREACH masking
		// of the default handler buys nothing and would break the plain cookie value the SPA echoes back.
		// Ingest authenticates with its own API key and carries no session, so it needs no CSRF token; CORS for it
		// is decided per origin from the PUBLIC keys' allowlists.
		http.csrf((csrf) -> csrf.csrfTokenRepository(csrfTokenRepository)
			.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
			.ignoringRequestMatchers(ApiPaths.INGEST, ApiPaths.SERVER_REGISTRATION, ApiPaths.MCP,
				ApiPaths.MCP + "/**"));
		http.addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class);
		http.addFilterBefore(new AbsoluteSessionTimeoutFilter(authProperties.absoluteSessionTimeout(), clock),
			SecurityContextHolderFilter.class);
		http.cors((cors) -> cors.configurationSource(ingestCorsConfiguration));
		return http.build();
	}
}
