package cc.fascinated.prism.identity.auth.config;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.identity.user.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends the session of a user who was disabled or deleted after signing in, so every endpoint rejects them with a
 * 401 and not only the ones that load the user. The check reads the database on each session request so a disabled
 * account loses access at once.
 */
public class DisabledUserFilter extends OncePerRequestFilter {

	private final UserRepository userRepository;

	public DisabledUserFilter(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
		throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user
			&& !userRepository.existsActiveById(user.id())) {
			SecurityContextHolder.clearContext();
			HttpSession session = request.getSession(false);
			if (session != null) {
				session.invalidate();
			}
		}
		filterChain.doFilter(request, response);
	}
}
