package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.common.validation.PropertyKeys;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * Checks a segment predicate and compiles it to a ClickHouse condition over the rows of an actor query's membership.
 * Each leaf reads the events of the project and actor kind the query binds, at the query's receipt watermark, so a
 * segment counts the same events the query does.
 */
public final class SegmentCompiler {

	/** Deepest nesting of conditions a predicate may have, counting the leaves. */
	public static final int MAX_DEPTH = 4;

	/** Most conditions a predicate may hold in total. */
	public static final int MAX_NODES = 16;

	/** Most conditions one {@code all} or {@code any} may combine. */
	public static final int MAX_CHILDREN = 8;

	/** Largest event count a leaf may compare against. */
	public static final int MAX_COUNT = 10_000;

	/** Longest event name a leaf may name, in characters. */
	public static final int MAX_EVENT_NAME_LENGTH = 128;

	/** Longest property value a leaf may compare, in characters. */
	public static final int MAX_VALUE_LENGTH = 256;

	/** Longest property key a leaf may name, in characters. */
	public static final int MAX_PROPERTY_KEY_LENGTH = 64;

	private SegmentCompiler() {
	}

	/**
	 * Checks a predicate's shape and bounds. Event names are checked against the project separately, since that needs
	 * the registry.
	 *
	 * @param root the predicate read from the request or the database
	 * @throws ApiException 400 {@code invalid_segment} when the predicate is missing a value, is out of bounds or names a
	 *                      range that ends before it starts
	 */
	public static void validate(SegmentNode root) {
		if (root == null) {
			throw invalid("predicate is required");
		}
		if (depth(root) > MAX_DEPTH) {
			throw invalid("predicate nests more than " + MAX_DEPTH + " levels deep");
		}
		if (size(root) > MAX_NODES) {
			throw invalid("predicate has more than " + MAX_NODES + " conditions");
		}
		validateNode(root);
	}

	/**
	 * Lists the event names a predicate reads.
	 *
	 * @param root a predicate that passed {@link #validate}
	 * @return the distinct event names, in the order the predicate names them
	 */
	public static Set<String> eventNames(SegmentNode root) {
		Set<String> names = new LinkedHashSet<>();
		collectEventNames(root, names);
		return names;
	}

	/**
	 * Compiles a predicate to a boolean expression over the {@code actor_id} column of the membership rows. Every leaf
	 * binds the project, actor kind and receipt parameters that {@link ActorSql#parameters} already supplies.
	 *
	 * @param root a predicate that passed {@link #validate}
	 * @return the condition, with no leading {@code AND} or {@code WHERE}
	 */
	public static String condition(SegmentNode root) {
		return switch (root) {
			case SegmentNode.All all -> joined(all.nodes(), " AND ");
			case SegmentNode.Any any -> joined(any.nodes(), " OR ");
			case SegmentNode.Not not -> "NOT (" + condition(not.node()) + ")";
			case SegmentNode.EventCount count -> "actor_id IN (" + memberships(count.eventName(),
				range(count.from(), count.to()), "", havingCount(count)) + ")";
			case SegmentNode.FirstOccurrence first -> "actor_id IN (" + memberships(first.eventName(), "",
				"", havingFirstInRange(first)) + ")";
			case SegmentNode.PropertyEquals property -> "actor_id IN (" + memberships(property.eventName(),
				range(property.from(), property.to()), " AND " + ActorSql.propertyText(property.property()) + " = "
					+ ClickHouseSql.literal(property.value()), "") + ")";
		};
	}

	private static void validateNode(SegmentNode node) {
		switch (node) {
			case SegmentNode.All all -> validateChildren(all.nodes());
			case SegmentNode.Any any -> validateChildren(any.nodes());
			case SegmentNode.Not not -> {
				if (not.node() == null) {
					throw invalid("not needs one condition");
				}
				validateNode(not.node());
			}
			case SegmentNode.EventCount count -> {
				validateEventName(count.eventName());
				if (count.min() == null || count.min() < 1 || count.min() > MAX_COUNT) {
					throw invalid("min must be a count from 1 to " + MAX_COUNT);
				}
				if (count.max() != null && (count.max() < count.min() || count.max() > MAX_COUNT)) {
					throw invalid("max must be a count from min to " + MAX_COUNT);
				}
				validateRange(count.from(), count.to());
			}
			case SegmentNode.FirstOccurrence first -> {
				validateEventName(first.eventName());
				validateRange(first.from(), first.to());
			}
			case SegmentNode.PropertyEquals property -> {
				validateEventName(property.eventName());
				if (!PropertyKeys.isValid(property.property(), MAX_PROPERTY_KEY_LENGTH)) {
					throw invalid("property must be a key of letters, digits and underscores");
				}
				if (property.value() == null || property.value().isEmpty()
					|| property.value().length() > MAX_VALUE_LENGTH) {
					throw invalid("value must be from 1 to " + MAX_VALUE_LENGTH + " characters");
				}
				validateRange(property.from(), property.to());
			}
		}
	}

	private static void validateChildren(List<SegmentNode> children) {
		if (children == null || children.isEmpty() || children.size() > MAX_CHILDREN) {
			throw invalid("a group needs from 1 to " + MAX_CHILDREN + " conditions");
		}
		for (SegmentNode child : children) {
			if (child == null) {
				throw invalid("a group cannot contain an empty condition");
			}
			validateNode(child);
		}
	}

	private static void validateEventName(String eventName) {
		if (eventName == null || eventName.isBlank() || eventName.length() > MAX_EVENT_NAME_LENGTH) {
			throw invalid("event_name must be from 1 to " + MAX_EVENT_NAME_LENGTH + " characters");
		}
	}

	private static void validateRange(LocalDate from, LocalDate to) {
		if (from == null || to == null) {
			throw invalid("from and to are required dates");
		}
		if (from.isAfter(to)) {
			throw invalid("from must be on or before to");
		}
	}

	private static int depth(SegmentNode node) {
		return 1 + switch (node) {
			case SegmentNode.All all -> maxDepth(all.nodes());
			case SegmentNode.Any any -> maxDepth(any.nodes());
			case SegmentNode.Not not -> not.node() == null ? 0 : depth(not.node());
			case SegmentNode.EventCount count -> 0;
			case SegmentNode.FirstOccurrence first -> 0;
			case SegmentNode.PropertyEquals property -> 0;
		};
	}

	private static int maxDepth(List<SegmentNode> children) {
		if (children == null) {
			return 0;
		}
		return children.stream().filter(Objects::nonNull).mapToInt(SegmentCompiler::depth).max().orElse(0);
	}

	private static int size(SegmentNode node) {
		return 1 + switch (node) {
			case SegmentNode.All all -> sizeOf(all.nodes());
			case SegmentNode.Any any -> sizeOf(any.nodes());
			case SegmentNode.Not not -> not.node() == null ? 0 : size(not.node());
			case SegmentNode.EventCount count -> 0;
			case SegmentNode.FirstOccurrence first -> 0;
			case SegmentNode.PropertyEquals property -> 0;
		};
	}

	private static int sizeOf(List<SegmentNode> children) {
		if (children == null) {
			return 0;
		}
		return children.stream().filter(Objects::nonNull).mapToInt(SegmentCompiler::size).sum();
	}

	private static void collectEventNames(SegmentNode node, Set<String> names) {
		switch (node) {
			case SegmentNode.All all -> all.nodes().forEach((child) -> collectEventNames(child, names));
			case SegmentNode.Any any -> any.nodes().forEach((child) -> collectEventNames(child, names));
			case SegmentNode.Not not -> collectEventNames(not.node(), names);
			case SegmentNode.EventCount count -> names.add(count.eventName());
			case SegmentNode.FirstOccurrence first -> names.add(first.eventName());
			case SegmentNode.PropertyEquals property -> names.add(property.eventName());
		}
	}

	/**
	 * Builds the subquery of the actors that have events of one name matching the filters and the group condition.
	 */
	private static String memberships(String eventName, String timeFilter, String propertyFilter, String having) {
		return "SELECT actor_id FROM events WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND actor_id != '' AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(List.of(eventName), "event_name") + timeFilter + propertyFilter
			+ " GROUP BY actor_id" + having;
	}

	private static String range(LocalDate from, LocalDate to) {
		return " AND timestamp >= fromUnixTimestamp64Milli(" + ActorSql.dayStartMillis(from)
			+ ") AND timestamp < fromUnixTimestamp64Milli(" + ActorSql.dayStartMillis(to.plusDays(1)) + ")";
	}

	private static String havingCount(SegmentNode.EventCount count) {
		String having = " HAVING count() >= " + count.min();
		return count.max() == null ? having : having + " AND count() <= " + count.max();
	}

	private static String havingFirstInRange(SegmentNode.FirstOccurrence first) {
		return " HAVING min(timestamp) >= fromUnixTimestamp64Milli(" + ActorSql.dayStartMillis(first.from())
			+ ") AND min(timestamp) < fromUnixTimestamp64Milli(" + ActorSql.dayStartMillis(first.to().plusDays(1)) + ")";
	}

	private static String joined(List<SegmentNode> nodes, String operator) {
		return "(" + String.join(operator, nodes.stream().map(SegmentCompiler::condition).toList()) + ")";
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_segment", message);
	}
}
