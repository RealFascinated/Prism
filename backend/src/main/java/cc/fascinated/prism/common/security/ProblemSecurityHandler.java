package cc.fascinated.prism.common.security;

import cc.fascinated.prism.common.exception.ProblemWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Renders failures raised inside the security filter chain, which never reach the MVC exception handler, in the
 * same problem+json shape with a stable {@code code}: 401 {@code unauthenticated} without a session and 403
 * {@code csrf_invalid} or {@code forbidden} when access is refused.
 */
@Component
public class ProblemSecurityHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

	private final JsonMapper jsonMapper;

	public ProblemSecurityHandler(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response,
		AuthenticationException authException) throws IOException {
		ProblemWriter.write(response, jsonMapper, HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in to continue");
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response,
		AccessDeniedException accessDeniedException) throws IOException {
		if (accessDeniedException instanceof CsrfException) {
			ProblemWriter.write(response, jsonMapper, HttpStatus.FORBIDDEN, "csrf_invalid",
				"The X-XSRF-TOKEN header is missing or invalid");
			return;
		}
		ProblemWriter.write(response, jsonMapper, HttpStatus.FORBIDDEN, "forbidden", "You do not have permission to do this");
	}
}
