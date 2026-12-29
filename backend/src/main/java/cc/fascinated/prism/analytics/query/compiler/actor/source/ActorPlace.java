package cc.fascinated.prism.analytics.query.compiler.actor.source;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import java.util.List;

/**
 * Where an actor query looks: at every partition together, or at one partition. The value itself is bound as the
 * {@code partitionValue} parameter.
 *
 * @param partition whether one partition is selected
 * @param names     the other names a proxy routes the partition's actors by, empty when there are none
 */
public record ActorPlace(boolean partition, List<String> names) {

	/** Every partition together. */
	public static final ActorPlace EVERYWHERE = new ActorPlace(false, List.of());

	/**
	 * @param partitionValue the selected partition, or {@code null} for every partition
	 * @param names          the other names the partition is routed by
	 * @return the place
	 */
	public static ActorPlace of(String partitionValue, List<String> names) {
		return partitionValue == null ? EVERYWHERE : new ActorPlace(true, names);
	}

	/**
	 * Selects the rows that say when an actor was observed. A partition that is routed by other names has more than one
	 * such row per actor.
	 *
	 * @return a condition over {@code scope} and {@code partition_key}
	 */
	public String observations() {
		return sessionsOrNames("");
	}

	/**
	 * Selects the rows that count events, so an event a partition reported about itself is not counted under its other
	 * names as well.
	 *
	 * @return a condition over {@code scope}, {@code partition_key} and {@code own_partition}
	 */
	public String countedEvents() {
		return sessionsOrNames(" AND own_partition != {partitionValue:String}");
	}

	/**
	 * Selects the rows that hold sessions, which only the partition itself reports.
	 *
	 * @return a condition over {@code scope} and {@code partition_key}
	 */
	public String sessions() {
		return partition ? "scope = 'partition' AND partition_key = {partitionValue:String}"
			: "scope = 'actor' AND partition_key = ''";
	}

	private String sessionsOrNames(String nameCondition) {
		return names.isEmpty() ? sessions() : "((" + sessions() + ") OR (scope = 'name' AND partition_key IN ("
			+ ActorSql.literals(names) + ")" + nameCondition + "))";
	}
}
