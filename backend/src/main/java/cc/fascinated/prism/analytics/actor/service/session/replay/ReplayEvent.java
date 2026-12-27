package cc.fascinated.prism.analytics.actor.service.session.replay;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.Comparator;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * One event of one actor on one stream, reduced to what the replay needs. Equal timestamps are ordered by role, then
 * receipt, then the properties the replay reads, so every run replays the same order regardless of how pages were cut.
 *
 * @param at event time in epoch milliseconds
 * @param receivedAt receipt time in epoch milliseconds, used only to break ties
 * @param role what the event means to its stream
 * @param partitionKey the partition the event belongs to, or the empty string for unpartitioned kinds
 * @param properties the event properties the replay reads, with numbers as {@link Number}; {@link ReplayInput} reads
 *                   only the keys its lanes use
 */
public record ReplayEvent(long at, long receivedAt, Role role, String partitionKey, Map<String, Object> properties) {

	/**
	 * Replay order: time, then role, then receipt, then the properties the replay reads. The declared order of
	 * {@link Role} puts a quit before a join at the same millisecond, so the quit closes the earlier connection first.
	 */
	public static final Comparator<ReplayEvent> ORDER = Comparator
		.comparingLong(ReplayEvent::at)
		.thenComparing(ReplayEvent::role)
		.thenComparingLong(ReplayEvent::receivedAt)
		.thenComparing(ReplayEvent::canonicalPayload)
		.thenComparing(ReplayEvent::partitionKey)
		.thenComparing(ReplayEvent::compareProperties);

	/**
	 * What an event means to its stream. The declaration order is the tie-break order at equal timestamps.
	 */
	public enum Role {
		QUIT,
		JOIN,
		MOVE,
		HEARTBEAT,
		EVIDENCE
	}

	public ReplayEvent {
		properties = CanonicalMap.freeze(properties);
	}

	/**
	 * Returns one immutable sorted view of a decoded property map, so the events of every replay lane can share it
	 * without each copying and sorting the same payload.
	 *
	 * @param properties the decoded properties
	 * @return an immutable map ordered by key
	 */
	static Map<String, Object> canonicalProperties(Map<String, Object> properties) {
		return CanonicalMap.freeze(properties);
	}

	/**
	 * @return the properties as a sorted, stable text, used to order events that share a timestamp and receipt
	 */
	public String canonicalPayload() {
		return properties.toString();
	}

	/**
	 * Breaks collisions in the display text without changing the order of payloads that already compare differently.
	 * Delimiters in strings and distinct scalar types can both produce the same display text.
	 * @param first the first event
	 * @param second the second event
	 * @return the order of the keys and typed values
	 */
	private static int compareProperties(ReplayEvent first, ReplayEvent second) {
		var firstEntries = first.properties.entrySet().iterator();
		var secondEntries = second.properties.entrySet().iterator();
		while (firstEntries.hasNext() && secondEntries.hasNext()) {
			var firstEntry = firstEntries.next();
			var secondEntry = secondEntries.next();
			int keyOrder = firstEntry.getKey().compareTo(secondEntry.getKey());
			if (keyOrder != 0) {
				return keyOrder;
			}
			Object firstValue = firstEntry.getValue();
			Object secondValue = secondEntry.getValue();
			if (firstValue == null || secondValue == null) {
				if (firstValue != secondValue) {
					return firstValue == null ? -1 : 1;
				}
				continue;
			}
			int typeOrder = firstValue.getClass().getName().compareTo(secondValue.getClass().getName());
			if (typeOrder != 0) {
				return typeOrder;
			}
			int valueOrder = firstValue.toString().compareTo(secondValue.toString());
			if (valueOrder != 0) {
				return valueOrder;
			}
		}
		return Boolean.compare(firstEntries.hasNext(), secondEntries.hasNext());
	}

	private static final class CanonicalMap extends AbstractMap<String, Object> {

		private final NavigableMap<String, Object> sorted;

		private CanonicalMap(NavigableMap<String, Object> sorted) {
			this.sorted = sorted;
		}

		static Map<String, Object> freeze(Map<String, Object> properties) {
			if (properties instanceof CanonicalMap) {
				return properties;
			}
			TreeMap<String, Object> copy = new TreeMap<>();
			copy.putAll(properties);
			return new CanonicalMap(Collections.unmodifiableNavigableMap(copy));
		}

		@Override
		public Set<Entry<String, Object>> entrySet() {
			return sorted.entrySet();
		}

		@Override
		public Object get(Object key) {
			return sorted.get(key);
		}

		@Override
		public boolean containsKey(Object key) {
			return sorted.containsKey(key);
		}

		@Override
		public int size() {
			return sorted.size();
		}

		@Override
		public boolean isEmpty() {
			return sorted.isEmpty();
		}
	}
}
