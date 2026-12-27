package cc.fascinated.prism.analytics.query.compiler.shared.model;

import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;

/**
 * The width of one time bucket. Buckets are aligned to UTC. The concrete intervals are declared from the narrowest to
 * the widest, which {@code QueryWindows#autoInterval} relies on when it resolves {@link #AUTO}.
 */
public enum QueryInterval implements WireNamed {

	AUTO("auto", 0),
	ONE_SECOND("1s", 1),
	TWO_SECONDS("2s", 2),
	FIVE_SECONDS("5s", 5),
	TEN_SECONDS("10s", 10),
	FIFTEEN_SECONDS("15s", 15),
	THIRTY_SECONDS("30s", 30),
	ONE_MINUTE("1m", 60),
	TWO_MINUTES("2m", 120),
	FIVE_MINUTES("5m", 300),
	TEN_MINUTES("10m", 600),
	FIFTEEN_MINUTES("15m", 900),
	THIRTY_MINUTES("30m", 1800),
	ONE_HOUR("1h", 3600),
	TWO_HOURS("2h", 7200),
	THREE_HOURS("3h", 10800),
	SIX_HOURS("6h", 21600),
	TWELVE_HOURS("12h", 43200),
	ONE_DAY("1d", 86400);

	private final String wireName;
	private final long seconds;

	QueryInterval(String wireName, long seconds) {
		this.wireName = wireName;
		this.seconds = seconds;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	/** Bucket width in seconds; 0 for {@link #AUTO}, which is resolved from the time range. */
	public long seconds() {
		return seconds;
	}
}
