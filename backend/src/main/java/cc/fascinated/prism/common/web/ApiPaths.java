package cc.fascinated.prism.common.web;

/**
 * Request paths that security, CORS and filters match on. Defined once so the matchers in different packages cannot
 * drift apart.
 */
public final class ApiPaths {

	public static final String INGEST = "/api/v1/ingest";

	/** The registration route a game server calls with its secret key; {@code {serverId}} is the server id path variable. */
	public static final String SERVER_REGISTRATION = "/api/v1/servers/{serverId}/registration";

	public static final String MCP = "/api/mcp";

	public static final String API_DOCS = "/api/v3/api-docs";
}
