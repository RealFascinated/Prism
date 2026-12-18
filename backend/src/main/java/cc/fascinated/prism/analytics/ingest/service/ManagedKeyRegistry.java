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

	/**
	 * Returns the owner of each registered value that has one. A pack names an owner property on a managed key to require
	 * that the event carrying the value comes from its owner; registries whose entities have no owner keep the default.
	 *
	 * @param projectId the project the values were sent to
	 * @param values the distinct registered values to look up, never empty
	 * @return the owner ID of each value that has one, keyed by the value
	 */
	default Map<String, UUID> ownersOf(UUID projectId, Collection<String> values) {
		return Map.of();
	}

	/**
	 * Creates any entities the batch names that the registry does not have yet, before {@link #refusals} checks the
	 * batch. Registries whose entities are added by ingest traffic override this; the default adds nothing.
	 * Implementations must accept concurrent registration of the same value without failing or duplicating it.
	 *
	 * @param projectId the project the batch was sent to
	 * @param owners the owner the batch named for each value, or {@code null} when it named none, keyed by the value
	 */
	default void registerMissing(UUID projectId, Map<String, String> owners) {
	}

	/**
	 * Whether a refused value is removed from its event and the event is stored anyway, instead of the event being
	 * rejected. Used where the value is an optional label whose absence must not lose the event's facts.
	 *
	 * @return {@code true} to drop refused values, {@code false} to reject the event
	 */
	default boolean dropsUnregistered() {
		return false;
	}
}
