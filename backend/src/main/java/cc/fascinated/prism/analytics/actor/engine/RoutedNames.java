package cc.fascinated.prism.analytics.actor.engine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The names proxies route to partitions, as they were when a kind was built. An actor that was sent to such a name was at
 * its partition, so both are counted together.
 *
 * @param partitions the partition of each name
 */
public record RoutedNames(Map<String, String> partitions) {

	public static final RoutedNames NONE = new RoutedNames(Map.of());

	/**
	 * @param names      the names
	 * @param partitions the partition of each, in the same order
	 * @return both together
	 */
	public static RoutedNames of(List<String> names, List<String> partitions) {
		if (names.isEmpty()) {
			return NONE;
		}
		Map<String, String> byName = HashMap.newHashMap(names.size());
		for (int index = 0; index < names.size(); index++) {
			byName.put(names.get(index), partitions.get(index));
		}
		return new RoutedNames(Map.copyOf(byName));
	}

	/**
	 * @param partition a partition, or {@code null}
	 * @return every name that is routed to it
	 */
	public Set<String> namesOf(String partition) {
		return partitions.entrySet().stream().filter((route) -> route.getValue().equals(partition)).map(Map.Entry::getKey)
			.collect(Collectors.toUnmodifiableSet());
	}
}
