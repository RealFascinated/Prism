package cc.fascinated.prism.analytics.ingest.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Every managed key registry in the application, looked up by the ID a pack names.
 */
@Component
public class ManagedKeyRegistries {

	private final Map<String, ManagedKeyRegistry> registriesById;

	/**
	 * Indexes the registries by ID.
	 *
	 * @param registries every registry bean
	 * @throws IllegalStateException when two registries share an ID
	 */
	public ManagedKeyRegistries(List<ManagedKeyRegistry> registries) {
		Map<String, ManagedKeyRegistry> byId = new HashMap<>();
		for (ManagedKeyRegistry registry : registries) {
			if (byId.put(registry.id(), registry) != null) {
				throw new IllegalStateException("Managed key registry " + registry.id() + " is registered twice");
			}
		}
		this.registriesById = Map.copyOf(byId);
	}

	/**
	 * Returns the IDs of every registry.
	 *
	 * @return the registry IDs
	 */
	public Set<String> ids() {
		return registriesById.keySet();
	}

	/**
	 * Returns the registry with an ID. Packs are validated against {@link #ids()} at load, so a missing ID is a
	 * programming error.
	 *
	 * @param id the registry ID
	 * @return the registry
	 * @throws IllegalStateException when no registry has the ID
	 */
	public ManagedKeyRegistry require(String id) {
		ManagedKeyRegistry registry = registriesById.get(id);
		if (registry == null) {
			throw new IllegalStateException("No managed key registry " + id);
		}
		return registry;
	}
}
