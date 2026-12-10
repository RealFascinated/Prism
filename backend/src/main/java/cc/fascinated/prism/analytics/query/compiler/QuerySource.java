package cc.fascinated.prism.analytics.query.compiler;

/**
 * Where a query reads its numbers from.
 */
public enum QuerySource implements WireNamed {

	EVENTS("events"),
	USAGE("usage"),
	METRICS("metrics");

	private final String wireName;

	QuerySource(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return wireName;
	}
}
