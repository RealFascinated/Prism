package cc.fascinated.prism.analytics.query.compiler;

/**
 * The direction rows of a table query are sorted in.
 */
public enum SortDirection implements WireNamed {

	ASC("asc", "ASC"),
	DESC("desc", "DESC");

	private final String wireName;
	private final String sql;

	SortDirection(String wireName, String sql) {
		this.wireName = wireName;
		this.sql = sql;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	/** The SQL keyword for the direction. */
	public String sql() {
		return sql;
	}
}
