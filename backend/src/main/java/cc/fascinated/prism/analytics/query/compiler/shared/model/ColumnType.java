package cc.fascinated.prism.analytics.query.compiler.shared.model;

public enum ColumnType implements WireNamed {

	GROUP("group"),
	METRIC("metric");

	private final String wireName;

	ColumnType(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return wireName;
	}
}
