package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.identity.token.service.AccessTokenService;
import cc.fascinated.prism.platform.mcp.auth.McpAuth;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Reads the arguments every tool shares, so each one fails the same way on a bad value.
 */
public final class McpArguments {

	/**
	 * Resolves the caller and the project argument of a tool call.
	 *
	 * @param context the context the transport passed to the tool
	 * @param project the project id argument
	 * @return the caller and the project
	 * @throws ApiException 400 {@code invalid_argument} for a malformed id, 401 {@code invalid_token}, 403
	 * {@code project_not_allowed} when the token is limited to other projects
	 */
	public static McpCall project(McpTransportContext context, String project) {
		AccessTokenPrincipal principal = McpAuth.require(context);
		UUID projectId = uuid(project, "project");
		AccessTokenService.requireProjectAllowed(principal, projectId);
		return new McpCall(principal.userId(), principal.name(), projectId);
	}

	/**
	 * Parses an id argument.
	 *
	 * @param value the text the model sent
	 * @param name the argument name, for the error message
	 * @return the id
	 * @throws ApiException 400 {@code invalid_argument} when the text is not an id
	 */
	public static UUID uuid(String value, String name) {
		try {
			return UUID.fromString(value.strip());
		} catch (IllegalArgumentException | NullPointerException invalid) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_argument",
				name + " must be an id as returned by the list tools");
		}
	}
}
