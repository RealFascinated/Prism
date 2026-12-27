package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.metric.MetricValidationResult;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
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
	 * Why an item was refused: the managed key whose value was refused and the code the item is rejected with.
	 *
	 * @param key the managed key that refused the item
	 * @param code the rejection code of the item
	 */
	public record Refusal(String key, RejectionCode code) {
	}

	/**
	 * Returns, for each item with a refused value, the managed key that refused it and why. An item refused by an earlier
	 * key is not checked again.
	 *
	 * @param projectId the project the batch was sent to
	 * @param registriesByKey the registry of each managed key
	 * @param valuesByKey the values of each managed key in the batch, keyed like {@code registriesByKey}
	 * @return the refused items' indexes, each with its refusal
	 */
	public static Map<Integer, Refusal> refusedIndexes(UUID projectId, Map<String, ManagedKeyRegistry> registriesByKey,
		Map<String, List<IndexedValue>> valuesByKey) {
		Map<Integer, Refusal> refused = new HashMap<>();
		for (Map.Entry<String, List<IndexedValue>> entry : valuesByKey.entrySet()) {
			List<IndexedValue> values = entry.getValue().stream()
				.filter((value) -> !refused.containsKey(value.index()))
				.toList();
			if (values.isEmpty()) {
				continue;
			}
			Set<String> distinct = values.stream().map(IndexedValue::value)
				.collect(Collectors.toCollection(LinkedHashSet::new));
			Map<String, RejectionCode> refusals = registriesByKey.get(entry.getKey()).refusals(projectId, distinct);
			for (IndexedValue value : values) {
				RejectionCode code = refusals.get(value.value());
				if (code != null) {
					refused.put(value.index(), new Refusal(entry.getKey(), code));
				}
			}
		}
		return refused;
	}

	/**
	 * A value of an owned managed key, with the owner the event named for it.
	 *
	 * @param index the item's index in the batch
	 * @param value the value of the managed key
	 * @param owner the owner the item names, or {@code null} when it names none
	 */
	public record OwnedValue(int index, String value, String owner) {
	}

	/**
	 * Refuses the items whose event names an owner other than the one the registry records for their value. An item
	 * already refused is not checked again, and a value the registry records no owner for is left to its refusal.
	 *
	 * @param projectId the project the batch was sent to
	 * @param registriesByKey the registry of each owned managed key
	 * @param valuesByKey the values of each owned managed key in the batch, keyed like {@code registriesByKey}
	 * @param refused the items already refused, which are kept as they are
	 * @return {@code refused} with the owner mismatches added
	 */
	public static Map<Integer, Refusal> refusedOwnerMismatches(UUID projectId,
		Map<String, ManagedKeyRegistry> registriesByKey, Map<String, List<OwnedValue>> valuesByKey,
		Map<Integer, Refusal> refused) {
		Map<Integer, Refusal> all = new HashMap<>(refused);
		for (Map.Entry<String, List<OwnedValue>> entry : valuesByKey.entrySet()) {
			List<OwnedValue> values = entry.getValue().stream()
				.filter((value) -> !all.containsKey(value.index()))
				.toList();
			if (values.isEmpty()) {
				continue;
			}
			Set<String> distinct = values.stream().map(OwnedValue::value)
				.collect(Collectors.toCollection(LinkedHashSet::new));
			Map<String, UUID> owners = registriesByKey.get(entry.getKey()).ownersOf(projectId, distinct);
			for (OwnedValue value : values) {
				UUID owner = owners.get(value.value());
				if (owner != null && !owner.toString().equals(value.owner())) {
					all.put(value.index(), new Refusal(entry.getKey(), RejectionCode.MANAGED_VALUE_OWNER_MISMATCH));
				}
			}
		}
		return all;
	}

	/**
	 * Describes why an item was refused for a managed key value.
	 *
	 * @param refusal the refusal of the item
	 * @return the message shown to the caller
	 */
	public static String refusalMessage(Refusal refusal) {
		if (refusal.code() == RejectionCode.SERVER_DELETED) {
			return "The " + refusal.key() + " value belongs to a deleted server and no longer accepts data";
		}
		if (refusal.code() == RejectionCode.MANAGED_VALUE_OWNER_MISMATCH) {
			return "The " + refusal.key() + " value is reported by another server in this project";
		}
		return "The " + refusal.key() + " value is not registered in this project";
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
		Map<Integer, Refusal> refused = refusedIndexes(projectId, registriesByKey, valuesByKey);
		if (refused.isEmpty()) {
			return result;
		}
		List<ValidatedMetric> kept = result.accepted().stream()
			.filter((point) -> !refused.containsKey(point.index()))
			.toList();
		List<RejectedMetric> rejected = new ArrayList<>(result.rejected());
		for (ValidatedMetric point : result.accepted()) {
			Refusal refusal = refused.get(point.index());
			if (refusal != null) {
				rejected.add(new RejectedMetric(point.index(), refusal.code().wireName(), refusalMessage(refusal)));
			}
		}
		rejected.sort(Comparator.comparingInt(RejectedMetric::index));
		return new MetricValidationResult(kept, rejected);
	}
}
