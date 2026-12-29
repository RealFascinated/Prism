package cc.fascinated.prism.analytics.game.minecraft.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

interface ListedHostLookup {

	/**
	 * Finds which of the given hosts a project lists. It runs for every batch with a join, so it does not set up an ORM
	 * query.
	 *
	 * @param projectId the project
	 * @param hosts the normalised hosts to check
	 * @return the hosts the project lists, a subset of {@code hosts}
	 */
	List<String> findListedHosts(UUID projectId, Collection<String> hosts);
}
