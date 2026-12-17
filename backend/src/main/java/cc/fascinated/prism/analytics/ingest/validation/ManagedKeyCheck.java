package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Finds the batch items whose managed key values are not registered in the project. Each key costs one registry lookup
 * for the whole batch, whatever its size.
 */
public final class ManagedKeyCheck {

	/**
	 * A value of a managed key and the position of the item it came from in its batch.
	 *
	 * @param index the item's index in the batch
	 * @param value the value of the managed key
	 */
	public record IndexedValue(int index, String value) {
	}

	/**
	 * Returns, for each item with an unregistered value, the managed key that refused it. An item refused by an earlier key
	 * is not checked again.
	 *
	 * @param projectId the project the batch was sent to
	 * @param registriesByKey the registry of each managed key
	 * @param valuesByKey the values of each managed key in the batch, keyed like {@code registriesByKey}
	 * @return the refused items' indexes, each with the key that refused it
	 */
	public static Map<Integer, String> refusedIndexes(UUID projectId, Map<String, ManagedKeyRegistry> registriesByKey,
		Map<String, List<IndexedValue>> valuesByKey) {
		Map<Integer, String> refused = new HashMap<>();
		for (Map.Entry<String, List<IndexedValue>> entry : valuesByKey.entrySet()) {
			List<IndexedValue> values = entry.getValue().stream()
				.filter((value) -> !refused.containsKey(value.index()))
				.toList();
			if (values.isEmpty()) {
				continue;
			}
			Set<String> distinct = values.stream().map(IndexedValue::value)
				.collect(Collectors.toCollection(LinkedHashSet::new));
			Set<String> unregistered = registriesByKey.get(entry.getKey()).unknownOrArchived(projectId, distinct);
			for (IndexedValue value : values) {
				if (unregistered.contains(value.value())) {
					refused.put(value.index(), entry.getKey());
				}
			}
		}
		return refused;
	}

	/**
	 * Describes why an item was refused for an unregistered managed key value.
	 *
	 * @param key the managed key that refused the item
	 * @return the message shown to the caller
	 */
	public static String refusalMessage(String key) {
		return "The " + key + " value is not registered in this project";
	}

	/**
	 * Refuses the accepted metrics whose managed label values are not registered in the project. A metric without a managed
	 * label is never checked, and each managed key costs one registry lookup for the whole batch.
	 *
	 * @param projectId the project the batch was sent to
	 * @param registriesByKey the registry of each managed label key
	 * @param result the metrics the validator accepted and rejected
	 * @return the metrics still accepted, with the refused ones added to the rejections in batch order
	 */
	public static MetricValidationResult withoutUnregisteredMetrics(UUID projectId,
		Map<String, ManagedKeyRegistry> registriesByKey, MetricValidationResult result) {
		if (registriesByKey.isEmpty()) {
			return result;
		}
		Map<String, List<IndexedValue>> valuesByKey = new LinkedHashMap<>();
		for (String key : registriesByKey.keySet()) {
			for (ValidatedMetric point : result.accepted()) {
				String value = point.labels().get(key);
				if (value != null) {
					valuesByKey.computeIfAbsent(key, (ignored) -> new ArrayList<>())
						.add(new IndexedValue(point.index(), value));
				}
			}
		}
		Map<Integer, String> refused = refusedIndexes(projectId, registriesByKey, valuesByKey);
		if (refused.isEmpty()) {
			return result;
		}
		List<ValidatedMetric> kept = result.accepted().stream()
			.filter((point) -> !refused.containsKey(point.index()))
			.toList();
		List<RejectedMetric> rejected = new ArrayList<>(result.rejected());
		for (ValidatedMetric point : result.accepted()) {
			String key = refused.get(point.index());
			if (key != null) {
				rejected.add(new RejectedMetric(point.index(), RejectionCode.UNREGISTERED_MANAGED_VALUE.wireName(),
					refusalMessage(key)));
			}
		}
		rejected.sort(Comparator.comparingInt(RejectedMetric::index));
		return new MetricValidationResult(kept, rejected);
	}
}
