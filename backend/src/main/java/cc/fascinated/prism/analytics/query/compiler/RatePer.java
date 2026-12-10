package cc.fascinated.prism.analytics.query.compiler;

/** The time unit a {@link Aggregation#RATE} counts per: a rate of 5 per {@code 1m} is 5 events a minute. */
public enum RatePer implements WireNamed {

	SECOND("1s", 1),
	MINUTE("1m", 60),
	HOUR("1h", 3600),
	DAY("1d", 86400);

	private final String wireName;
	private final long seconds;

	RatePer(String wireName, long seconds) {
		this.wireName = wireName;
		this.seconds = seconds;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	/** The length of the unit in seconds. */
	public long seconds() {
		return seconds;
	}
}
