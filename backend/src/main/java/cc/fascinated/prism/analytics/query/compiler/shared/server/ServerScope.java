package cc.fascinated.prism.analytics.query.compiler.shared.server;

import java.util.List;
import java.util.UUID;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;

/**
 * A server a query is scoped to, as the caller's {@code server_scope} names it. The alternate names are the backend names
 * a proxy routes players to the server by; events that carry one in {@code to_server} count for the server too.
 *
 * @param serverId       the server's ID
 * @param alternateNames the names other than the ID that the server's events carry, empty when there are none
 */
public record ServerScope(UUID serverId, List<String> alternateNames) {

	/** The event property that holds the ID of the server that reported the event. */
	public static final String SERVER_PROPERTY = "server";

	/** The event property that holds the backend name a proxy routed a player to. */
	public static final String SERVER_NAME_PROPERTY = "to_server";

	/**
	 * Resolves a {@code server_scope} value to a server of the project.
	 *
	 * @param resolver    looks up the server's alternate names
	 * @param projectId   the project the query runs in
	 * @param serverScope the raw value from the request
	 * @return the resolved scope
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the value is not a UUID or
	 *                      names no server of the project
	 */
	public static ServerScope resolve(ServerScopeResolver resolver, UUID projectId, String serverScope) {
		UUID serverId;
		try {
			serverId = UUID.fromString(serverScope);
		} catch (IllegalArgumentException exception) {
			throw QueryErrors.invalid("server_scope must be a server ID");
		}
		List<String> alternateNames = resolver.alternateNames(projectId, serverId)
			.orElseThrow(() -> QueryErrors.invalid("server_scope must be a server of this project"));
		return new ServerScope(serverId, List.copyOf(alternateNames));
	}
}
