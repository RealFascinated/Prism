package cc.fascinated.prism.analytics.query.compiler;

/**
 * The comparison a filter applies.
 */
public enum FilterOperator implements WireNamed {

	EQ("eq"),
	NEQ("neq"),
	IN("in"),
	CONTAINS("contains"),
	STARTS_WITH("starts_with"),
	ENDS_WITH("ends_with"),
	GT("gt"),
	LT("lt");

	private final String wireName;

	FilterOperator(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return wireName;
	}
}
