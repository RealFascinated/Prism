package cc.fascinated.prism.analytics.game.minecraft.server.repository;

import cc.fascinated.prism.analytics.game.minecraft.server.model.ServerIngestState;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

interface ServerIngestLookup {

	/**
	 * Returns whether each of the given servers may receive data, in one lookup. An ID that is absent from the result is
	 * not a server of the project. It runs for every batch, so it does not set up an ORM query.
	 *
	 * @param projectId the project
	 * @param serverIds the server IDs to check
	 * @return the matching servers, a subset of the given IDs
	 */
	List<ServerIngestState> findIngestStates(UUID projectId, Collection<UUID> serverIds);
}
