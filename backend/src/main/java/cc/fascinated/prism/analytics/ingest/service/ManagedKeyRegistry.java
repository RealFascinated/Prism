package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import java.util.Collection;
import java.util.Map;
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
	 * Returns why each refused value is refused. A value that is absent from the result is registered. Archived entities
	 * and values that cannot be an entity ID are {@link RejectionCode#UNREGISTERED_MANAGED_VALUE}; an entity that was
	 * deleted is refused with its own code, so callers can tell the two apart. Implementations answer the whole batch
	 * with one lookup.
	 *
	 * @param projectId the project the values were sent to
	 * @param values the distinct values to check, never empty
	 * @return the refusal code of each refused value, keyed by the value
	 */
	Map<String, RejectionCode> refusals(UUID projectId, Collection<String> values);
}
