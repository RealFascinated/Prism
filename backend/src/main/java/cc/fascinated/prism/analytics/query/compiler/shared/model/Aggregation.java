package cc.fascinated.prism.analytics.query.compiler.shared.model;

import java.util.ArrayList;
import java.util.List;

/**
 * How the events of one bucket are reduced to a number. {@link #RATE} is the event count per time unit (its {@code per}):
 * a bucket's count scaled by {@code per} over the bucket width, and over the whole requested range in a table. Unlike
 * {@link #COUNT} it is not {@link #additive()}: the rates of several buckets average, they do not add up. {@link #FIRST_SEEN} and {@link #LAST_SEEN} reduce to the time
 * of the oldest or newest event, in epoch milliseconds.
 */
public enum Aggregation implements WireNamed {

	COUNT("count", false, true, true),
	RATE("rate", false, true, true),
	SUM("sum", true, true, true),
	AVG("avg", true, true, false),
	MIN("min", true, true, false),
	MAX("max", true, true, false),
	UNIQUE_ACTORS("unique_actors", false, false, true),
	UNIQUE("unique", false, false, true),
	LATEST("latest", true, false, false),
	EARLIEST("earliest", true, false, false),
	P50("p50", true, false, false),
	P90("p90", true, false, false),
	P95("p95", true, false, false),
	P99("p99", true, false, false),
	FIRST_SEEN("first_seen", false, true, false),
	LAST_SEEN("last_seen", false, true, false),
	SHARE_OF_COHORT("share_of_cohort", false, false, false);

	private final String wireName;
	private final boolean usesValue;
	private final boolean rollupCapable;
	private final boolean zeroFilled;

	Aggregation(String wireName, boolean usesValue, boolean rollupCapable, boolean zeroFilled) {
		this.wireName = wireName;
		this.usesValue = usesValue;
		this.rollupCapable = rollupCapable;
		this.zeroFilled = zeroFilled;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	/** Whether the aggregation reduces a numeric value (the event value or a property) and not the events. */
	public boolean usesValue() {
		return usesValue;
	}

	/** Whether a {@code property} may be given: numeric ones for {@link #usesValue()}, any text property for {@link #UNIQUE}. */
	public boolean acceptsProperty() {
		return usesValue || this == UNIQUE;
	}

	/** Whether {@code events_hourly} holds enough to answer it. */
	public boolean rollupCapable() {
		return rollupCapable;
	}

	/**
	 * Whether the aggregation with this wire name is {@link #additive()}.
	 *
	 * @param wireName the aggregation name from a request or document; unknown names are not additive
	 */
	public static boolean isAdditive(String wireName) {
		Aggregation aggregation = find(wireName);
		return aggregation != null && aggregation.additive();
	}

	/**
	 * Whether the aggregation with this wire name reduces a numeric value; unknown names do not.
	 *
	 * @param wireName the aggregation name from a request or document
	 */
	public static boolean usesValue(String wireName) {
		Aggregation aggregation = find(wireName);
		return aggregation != null && aggregation.usesValue;
	}

	/**
	 * Finds the aggregation with the given wire name.
	 *
	 * @param wireName the aggregation name from a request or document
	 * @return the aggregation, or {@code null} when the name is unknown
	 */
	private static Aggregation find(String wireName) {
		for (Aggregation aggregation : values()) {
			if (aggregation.wireName.equals(wireName)) {
				return aggregation;
			}
		}
		return null;
	}

	/**
	 * The aggregations that accept a {@code property}, as a request error lists them: the numeric ones, then the text
	 * one, then the percentiles as a single group because they all accept one.
	 *
	 * @return the wire names, such as {@code sum, avg and percentiles}
	 */
	public static String propertyAcceptors() {
		List<String> numeric = new ArrayList<>();
		List<String> text = new ArrayList<>();
		boolean percentiles = false;
		for (Aggregation aggregation : values()) {
			if (!aggregation.acceptsProperty()) {
				continue;
			}
			if (aggregation.isPercentile()) {
				percentiles = true;
			} else if (aggregation.usesValue()) {
				numeric.add(aggregation.wireName());
			} else {
				text.add(aggregation.wireName());
			}
		}
		numeric.addAll(text);
		if (percentiles) {
			numeric.add("percentiles");
		}
		return renderWireNames(numeric, "and");
	}

	/**
	 * Renders names the way a request error lists them: comma separated, with {@code conjunction} before the last.
	 *
	 * @param names       the names in their declared order
	 * @param conjunction the word before the last name
	 * @return the names as one string, such as {@code 1s, 1m, 1h or 1d}
	 */
	static String renderWireNames(List<String> names, String conjunction) {
		if (names.size() < 2) {
			return String.join("", names);
		}
		return String.join(", ", names.subList(0, names.size() - 1)) + " " + conjunction + " " + names.getLast();
	}

	/** Whether per-bucket values add up to the value over the whole range, so a series can be summed. */
	public boolean additive() {
		return this == COUNT || this == SUM;
	}

	/**
	 * Whether a grouped series ranks its groups by the sum of their buckets: the additive aggregations plus rates, which
	 * are scaled per bucket. Averages, uniques, extremes and percentiles rank by their highest bucket instead.
	 */
	public boolean summedAcrossBuckets() {
		return additive() || this == RATE;
	}

	/**
	 * Every percentile level, ascending. A query computes all of them in one multi-level quantile function, so the
	 * percentiles it asks for share one state and one sort of the values; a level nobody reads costs nothing extra.
	 */
	public static final String PERCENTILE_LEVELS = "0.5, 0.9, 0.95, 0.99";

	/**
	 * The position of this percentile's level in {@link #PERCENTILE_LEVELS}, counting from 1 as ClickHouse arrays do, or
	 * 0 for an aggregation that is not a percentile.
	 */
	public int percentileRank() {
		return switch (this) {
			case P50 -> 1;
			case P90 -> 2;
			case P95 -> 3;
			case P99 -> 4;
			default -> 0;
		};
	}

	/** Whether the aggregation is a percentile, which is computed from the value distribution rather than reduced. */
	public boolean isPercentile() {
		return percentileRank() > 0;
	}

	/** Whether an empty bucket is 0; otherwise it has no value (null). */
	public boolean zeroFilled() {
		return zeroFilled;
	}
}
