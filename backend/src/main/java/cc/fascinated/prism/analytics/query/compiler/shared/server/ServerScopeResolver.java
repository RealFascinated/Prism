package cc.fascinated.prism.analytics.query.compiler.shared.server;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Tells the query compiler which event values belong to a server besides the server's own ID. The game package
 * implements it, so the query layer never reads a game's registry itself.
 */
public interface ServerScopeResolver {

	/**
	 * Lists the names other than the server's ID that events of the server carry.
	 *
	 * @param projectId the project the query runs in
	 * @param serverId  the server the query is scoped to
	 * @return the names, empty when events only carry the ID; empty optional when the ID is not a server of the project
	 */
	Optional<List<String>> alternateNames(UUID projectId, UUID serverId);
}
