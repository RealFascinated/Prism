package cc.fascinated.prism.analytics.ingest.validation.actor;

import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.ManagedKey;
import com.networknt.schema.Schema;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * What a pack says about events, indexed the way the validator asks for it. A pack never changes while the server runs,
 * so this is built once per pack and no batch or event scans the pack again.
 */
public final class IngestCatalogue {

	private final Map<String, CataloguedEvent> eventsByName = new HashMap<>();
	private final Set<String> declaredKeys = new HashSet<>();
	private final Map<String, ManagedKeyRegistry> managedKeys;
	private final Map<String, String> managedKeyOwners = new LinkedHashMap<>();

	/**
	 * Indexes a pack.
	 *
	 * @param pack the pack
	 * @param managedKeys the registry of each managed key of the pack, by key
	 */
	public IngestCatalogue(ProjectPack pack, Map<String, ManagedKeyRegistry> managedKeys) {
		for (EventDescriptor event : pack.events()) {
			Set<String> fieldKeys = new HashSet<>();
			for (EventField field : event.fields()) {
				fieldKeys.add(field.key());
			}
			declaredKeys.addAll(fieldKeys);
			eventsByName.put(event.name(), new CataloguedEvent(event, fieldKeys, Set.copyOf(event.layers()),
				pack.propertySchemas().get(event.name())));
		}
		this.managedKeys = managedKeys;
		for (ManagedKey managed : pack.managedKeys()) {
			if (managed.owner() != null) {
				managedKeyOwners.put(managed.key(), managed.owner());
			}
		}
	}

	/**
	 * Finds an event the pack describes.
	 *
	 * @param name the event name
	 * @return the event, or {@code null} for one the pack does not describe
	 */
	public CataloguedEvent event(String name) {
		return eventsByName.get(name);
	}

	/**
	 * Tells whether any described event declares a property key.
	 *
	 * @param key the property key
	 * @return whether some event of the pack declares it
	 */
	boolean isDeclared(String key) {
		return declaredKeys.contains(key);
	}

	/**
	 * @return the registry of each event property and metric label whose values must name registered entities
	 */
	public Map<String, ManagedKeyRegistry> managedKeys() {
		return managedKeys;
	}

	/**
	 * @return the event property that must name each managed key's owner, for the keys that declare one
	 */
	public Map<String, String> managedKeyOwners() {
		return managedKeyOwners;
	}

	/**
	 * An event the pack describes.
	 *
	 * @param descriptor the event as the pack declares it
	 * @param fieldKeys the property keys the event declares
	 * @param layers the layers that may send the event
	 * @param schema the property schema the event must satisfy, or {@code null} for none
	 */
	public record CataloguedEvent(EventDescriptor descriptor, Set<String> fieldKeys, Set<String> layers, Schema schema) {
	}
}
