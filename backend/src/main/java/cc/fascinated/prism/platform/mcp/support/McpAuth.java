package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.token.model.AccessTokenPrincipal;
import cc.fascinated.prism.platform.mcp.auth.McpAuthFilter;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Optional;
import org.springframework.http.HttpStatus;

/**
 * Resolves the caller of an MCP tool. {@code McpAuthFilter} authenticates the HTTP request and the transport copies
 * the principal into the {@link McpTransportContext} handed to each tool, so nothing depends on the request thread.
 */
public final class McpAuth {

	public static final String PRINCIPAL_KEY = "prism.accessTokenPrincipal";

	/**
	 * The token behind a tool call.
	 *
	 * @param context the context the transport passed to the tool
	 * @return the principal
	 * @throws ApiException 401 {@code invalid_token} when the transport carried no principal
	 */
	public static AccessTokenPrincipal require(McpTransportContext context) {
		return find(context).orElseThrow(
			() -> new ApiException(HttpStatus.UNAUTHORIZED, "invalid_token", "The access token is not valid"));
	}

	/**
	 * The token behind a tool call, if the transport carried one.
	 *
	 * @param context the context the transport passed to the tool
	 * @return the principal, or empty
	 */
	public static Optional<AccessTokenPrincipal> find(McpTransportContext context) {
		if (context != null && context.get(PRINCIPAL_KEY) instanceof AccessTokenPrincipal principal) {
			return Optional.of(principal);
		}
		return Optional.empty();
	}
}
