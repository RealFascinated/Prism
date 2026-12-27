package cc.fascinated.prism.analytics.ingest.validation.actor;

import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The field and layer sets of a pack's event catalogue, built once for a batch so no event scans the catalogue again.
 */
public final class PackFieldSets {

	private final Set<String> declaredAnywhere = new HashSet<>();
	private final Map<String, Set<String>> declaredByEvent = new HashMap<>();
	private final Map<String, Set<String>> layersByEvent = new HashMap<>();

	/**
	 * Indexes a catalogue.
	 *
	 * @param eventsByName the described events of the pack by name
	 */
	public PackFieldSets(Map<String, EventDescriptor> eventsByName) {
		for (EventDescriptor event : eventsByName.values()) {
			Set<String> declared = new HashSet<>();
			for (EventField field : event.fields()) {
				declared.add(field.key());
			}
			declaredAnywhere.addAll(declared);
			declaredByEvent.put(event.name(), declared);
			layersByEvent.put(event.name(), Set.copyOf(event.layers()));
		}
	}

	/**
	 * Tells whether any described event declares a property key.
	 *
	 * @param key the property key
	 * @return whether some event of the catalogue declares it
	 */
	boolean declaredAnywhere(String key) {
		return declaredAnywhere.contains(key);
	}

	/**
	 * Tells whether an event declares a property key.
	 *
	 * @param eventName the described event
	 * @param key       the property key
	 * @return whether the event declares it
	 */
	boolean declaredBy(String eventName, String key) {
		return declaredByEvent.get(eventName).contains(key);
	}

	/**
	 * Returns the layers an event declares.
	 *
	 * @param eventName the described event
	 * @return the layer names
	 */
	Set<String> layersOf(String eventName) {
		return layersByEvent.get(eventName);
	}
}
