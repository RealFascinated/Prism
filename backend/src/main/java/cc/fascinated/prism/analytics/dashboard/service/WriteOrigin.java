package cc.fascinated.prism.analytics.dashboard.service;

/**
 * Where a dashboard save came from when it was not the app itself. It is stored on the revision and added to the audit
 * entry, so history shows who changed a dashboard and through what.
 *
 * @param via the channel, like {@code mcp}
 * @param name what identifies the caller within the channel, like an access token name
 */
public record WriteOrigin(String via, String name) {

	public static final String MCP = "mcp";

	/**
	 * The origin of a save made through the MCP server.
	 *
	 * @param tokenName the name of the access token that made it
	 * @return the origin
	 */
	public static WriteOrigin mcp(String tokenName) {
		return new WriteOrigin(MCP, tokenName);
	}
}
