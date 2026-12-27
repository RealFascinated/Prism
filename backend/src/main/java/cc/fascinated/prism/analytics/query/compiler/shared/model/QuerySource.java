package cc.fascinated.prism.analytics.query.compiler.shared.model;

public enum QuerySource implements WireNamed {

	EVENTS("events"),
	USAGE("usage"),
	METRICS("metrics"),
	ACTORS("actors");

	private final String wireName;

	QuerySource(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	/**
	 * Parses the {@code source} of a request, where an absent source reads events.
	 *
	 * @param requestSource the wire name from the request, or {@code null}
	 * @return the source
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the name is not a source
	 */
	public static QuerySource of(String requestSource) {
		return requestSource == null ? EVENTS : WireNamed.parse(QuerySource.class, requestSource, "source");
	}
}
