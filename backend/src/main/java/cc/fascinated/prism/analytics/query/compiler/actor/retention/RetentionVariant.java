package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;

/**
 * How an offset counts a return. {@code EXACT} needs activity on the offset day, {@code ROLLING} needs any activity from
 * the offset through the horizon, and {@code SURVIVAL} needs activity on every day from day zero through the offset.
 */
public enum RetentionVariant implements WireNamed {

	EXACT("exact"),
	ROLLING("rolling"),
	SURVIVAL("survival");

	private final String wireName;

	RetentionVariant(String wireName) {
		this.wireName = wireName;
	}

	/**
	 * @return the name the query uses
	 */
	public String wireName() {
		return this.wireName;
	}
}
