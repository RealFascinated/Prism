package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.config.LoginSessionContext;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.identity.user.UserRow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.stereotype.Service;

/**
 * Creates and destroys the Spring Session JDBC session that represents a login.
 */
@Service
public class SessionManager {

	private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();
	private final SecurityContextLogoutHandler logoutHandler = new SecurityContextLogoutHandler();
	private final CsrfAuthenticationStrategy csrfAuthenticationStrategy;

	private final JdbcClient jdbcClient;

	public SessionManager(CookieCsrfTokenRepository csrfTokenRepository, JdbcClient jdbcClient) {
		this.jdbcClient = jdbcClient;
		this.csrfAuthenticationStrategy = new CsrfAuthenticationStrategy(csrfTokenRepository);
		this.csrfAuthenticationStrategy.setRequestHandler(new CsrfTokenRequestAttributeHandler());
	}

	/**
	 * Starts a session for the user. An existing session id and the CSRF token are rotated so values planted before
	 * login cannot be reused.
	 *
	 * @param user the authenticated user
	 * @param request the login request
	 * @param response the login response
	 */
	public void start(UserRow user, HttpServletRequest request, HttpServletResponse response) {
		if (request.getSession(false) != null) {
			request.changeSessionId();
		}
		SecurityContext context = LoginSessionContext.create(user.getId(), user.getRole() == UserRole.ADMIN);
		Authentication authentication = context.getAuthentication();
		SecurityContextHolder.getContextHolderStrategy().setContext(context);
		securityContextRepository.saveContext(context, request, response);
		csrfAuthenticationStrategy.onAuthentication(authentication, request, response);
		CsrfToken rotatedToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
		if (rotatedToken != null) {
			// The strategy only clears the old cookie and defers the new token; reading it writes the new cookie now.
			rotatedToken.getToken();
		}
	}

	/**
	 * Invalidates the current session and clears the security context.
	 *
	 * @param request the logout request
	 * @param response the logout response
	 */
	public void end(HttpServletRequest request, HttpServletResponse response) {
		logoutHandler.logout(request, response, null);
	}

	/**
	 * Deletes every session of a user, on every device, in one statement. The principal name of a session is the user
	 * id; the session's attributes go with it.
	 *
	 * @param userId the user whose sessions end
	 */
	public void endAll(UUID userId) {
		jdbcClient.sql("DELETE FROM spring_session WHERE principal_name = :principalName")
			.param("principalName", userId.toString()).update();
	}

	/**
	 * Deletes every session of a user except one, so a security change ends the sessions on other devices while the
	 * session that made the change stays signed in.
	 *
	 * @param userId the user whose other sessions end
	 * @param keptSessionId the id of the session to keep
	 */
	public void endOthers(UUID userId, String keptSessionId) {
		jdbcClient.sql("DELETE FROM spring_session WHERE principal_name = :principalName AND session_id <> :keptSessionId")
			.param("principalName", userId.toString()).param("keptSessionId", keptSessionId).update();
	}
}
