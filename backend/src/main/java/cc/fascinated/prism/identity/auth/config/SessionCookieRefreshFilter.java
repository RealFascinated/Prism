package cc.fascinated.prism.identity.auth.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.CookieSerializer.CookieValue;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Re-sends the session cookie on every request that carries a live session, so the browser's copy lasts a full
 * session timeout from the latest request rather than from login. Spring Session only writes the cookie when the
 * session id changes, so without this the cookie would lapse while the session was still in use.
 */
public class SessionCookieRefreshFilter extends OncePerRequestFilter {

	private final CookieSerializer cookieSerializer;

	public SessionCookieRefreshFilter(CookieSerializer cookieSerializer) {
		this.cookieSerializer = cookieSerializer;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {
		HttpSession session = request.getSession(false);
		if (session != null) {
			cookieSerializer.writeCookieValue(new CookieValue(request, response, session.getId()));
		}
		filterChain.doFilter(request, response);
	}
}
