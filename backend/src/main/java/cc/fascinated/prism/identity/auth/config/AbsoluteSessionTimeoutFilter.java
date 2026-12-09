package cc.fascinated.prism.identity.auth.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Spring Session only expires idle sessions, so this enforces the absolute lifetime: a session older than the limit
 * is invalidated before security loads it, however recently it was used.
 */
public class AbsoluteSessionTimeoutFilter extends OncePerRequestFilter {

	private final Duration maxAge;
	private final Clock clock;

	public AbsoluteSessionTimeoutFilter(Duration maxAge, Clock clock) {
		this.maxAge = maxAge;
		this.clock = clock;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {
		HttpSession session = request.getSession(false);
		if (session != null && session.getCreationTime() + maxAge.toMillis() < clock.millis()) {
			session.invalidate();
		}
		filterChain.doFilter(request, response);
	}
}
