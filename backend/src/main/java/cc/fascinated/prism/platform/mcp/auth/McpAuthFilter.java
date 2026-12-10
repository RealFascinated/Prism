package cc.fascinated.prism.platform.mcp.auth;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.service.AccessTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Requires a valid access token in {@code Authorization: Bearer} on the MCP endpoint and hands it to the transport as
 * a request attribute. Session cookies are never looked at here, so a signed-in browser gets no access.
 */
public class McpAuthFilter extends OncePerRequestFilter {

	public static final String PRINCIPAL_ATTRIBUTE = McpAuthFilter.class.getName() + ".principal";
	private static final String BEARER_PREFIX = "Bearer ";

	private final AccessTokenService accessTokenService;
	private final JsonMapper jsonMapper;

	public McpAuthFilter(AccessTokenService accessTokenService, JsonMapper jsonMapper) {
		this.accessTokenService = accessTokenService;
		this.jsonMapper = jsonMapper;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		AccessTokenPrincipal principal;
		try {
			String token = bearerValue(request.getHeader("Authorization"));
			if (token == null) {
				throw new ApiException(HttpStatus.UNAUTHORIZED, "missing_token",
					"Send the access token as an Authorization: Bearer prm_... header; session cookies are not accepted");
			}
			principal = accessTokenService.authenticate(token);
		} catch (ApiException exception) {
			response.setStatus(HttpStatus.UNAUTHORIZED.value());
			response.setHeader("WWW-Authenticate", "Bearer");
			response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
			response.setCharacterEncoding(StandardCharsets.UTF_8.name());
			response.getWriter().write(jsonMapper.writeValueAsString(Map.of("type", "about:blank", "title",
				HttpStatus.UNAUTHORIZED.getReasonPhrase(), "status", HttpStatus.UNAUTHORIZED.value(), "detail",
				exception.getMessage(), "code", exception.getCode())));
			return;
		}
		request.setAttribute(PRINCIPAL_ATTRIBUTE, principal);
		chain.doFilter(request, response);
	}

	private static String bearerValue(String header) {
		if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
			return null;
		}
		return header.substring(BEARER_PREFIX.length()).strip();
	}
}
