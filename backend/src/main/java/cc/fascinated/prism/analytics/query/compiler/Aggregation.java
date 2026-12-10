package cc.fascinated.prism.analytics.query.compiler;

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
	FIRST_SEEN("first_seen", false, false, false),
	LAST_SEEN("last_seen", false, false, false),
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
		return COUNT.wireName.equals(wireName) || SUM.wireName.equals(wireName);
	}

	/** Whether per-bucket values add up to the value over the whole range, so a series can be summed. */
	public boolean additive() {
		return this == COUNT || this == SUM;
	}

	/** Whether an empty bucket is 0; otherwise it has no value (null). */
	public boolean zeroFilled() {
		return zeroFilled;
	}
}
