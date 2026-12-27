package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;

/**
 * The acquisition period a retention matrix row covers. A week starts on Monday, UTC; a month is a calendar month.
 */
public enum RetentionPeriod implements WireNamed {

	DAY("day"),
	WEEK("week"),
	MONTH("month");

	private final String wireName;

	RetentionPeriod(String wireName) {
		this.wireName = wireName;
	}

	/**
	 * @return the name the query uses
	 */
	public String wireName() {
		return this.wireName;
	}
}
