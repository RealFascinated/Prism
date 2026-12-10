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

	/**
	 * Checks {@code per}: it is required for a rate and meaningless for any other aggregation.
	 *
	 * @param aggregation the aggregation it belongs to
	 * @param per         the unit from the request, or {@code null}
	 * @param fieldName   the request field, for the error message
	 * @return the unit of a rate, or {@code null} for another aggregation
	 */
	public static RatePer require(Aggregation aggregation, String per, String fieldName) {
		if (aggregation != Aggregation.RATE) {
			if (per != null) {
				throw QueryErrors.invalid(fieldName + " can only be used with rate");
			}
			return null;
		}
		if (per == null) {
			throw QueryErrors.invalid(fieldName + " is required for rate: 1s, 1m, 1h or 1d");
		}
		return WireNamed.parse(RatePer.class, per, fieldName);
	}

	/**
	 * Scales a count taken over a window to a rate. The numbers are server-derived constants, never request text.
	 *
	 * @param countExpression the SQL expression of the count
	 * @param windowSeconds   the length of the window the count covers
	 * @return the SQL expression of the count per unit
	 */
	public String scale(String countExpression, long windowSeconds) {
		return "(" + countExpression + " * " + seconds + " / " + windowSeconds + ")";
	}
}
