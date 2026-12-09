package cc.fascinated.prism.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;

/**
 * Renders failures raised inside the security filter chain, which never reach the MVC exception handler, in the
 * same problem+json shape with a stable {@code code}: 401 {@code unauthenticated} without a session and 403
 * {@code csrf_invalid} or {@code forbidden} when access is refused.
 */
@Component
public class ProblemSecurityHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
		AuthenticationException authException) throws IOException {
		write(response, HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in to continue");
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
		AccessDeniedException accessDeniedException) throws IOException {
		if (accessDeniedException instanceof CsrfException) {
			write(response, HttpStatus.FORBIDDEN, "csrf_invalid", "The X-XSRF-TOKEN header is missing or invalid");
			return;
		}
		write(response, HttpStatus.FORBIDDEN, "forbidden", "You do not have permission to do this");
	}

	private static void write(HttpServletResponse response, HttpStatus status, String code, String detail)
		throws IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
			+ "\",\"status\":" + status.value() + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\"}");
	}
}
