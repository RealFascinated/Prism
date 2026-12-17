package cc.fascinated.prism.analytics.ingest.service;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Decides which values of a managed key are registered in a project. A pack names a registry for each managed key, so
 * ingest checks the values of that key against registered entities; the core knows only this contract, not what the
 * entities are.
 */
public interface ManagedKeyRegistry {

	/**
	 * Returns the registry ID a pack names in its {@code managedKeys}.
	 *
	 * @return the registry ID
	 */
	String id();

	/**
	 * Returns the values that are not registered in the project. Archived entities count as unregistered, and a value
	 * that cannot be an entity ID counts as unregistered too. Implementations answer the whole batch with one lookup.
	 *
	 * @param projectId the project the values were sent to
	 * @param values the distinct values to check, never empty
	 * @return the unregistered values, a subset of {@code values}
	 */
	Set<String> unknownOrArchived(UUID projectId, Collection<String> values);
}
