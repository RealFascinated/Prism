package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.query.compiler.shared.WireNamed;

/**
 * A measure a presence query answers. Each measure reads its own statements, so a request names exactly one.
 */
public enum PresenceMeasure implements WireNamed {

	/** Distinct actors with a qualifying observation inside the requested range, counted over retained history. */
	RETAINED_REACH("retained_reach"),
	/** Actors whose earliest retained qualifying observation falls inside the requested range. */
	FIRST_OBSERVED_COUNT("first_observed_count"),
	/** Current, concurrent and peak presence per bucket, with the exact instant of each bucket's peak. */
	PRESENCE_SERIES("presence_series"),
	/** Actors in a scoped set, split by their first-touch value. */
	ACQUISITION_BREAKDOWN("acquisition_breakdown");

	private final String wireName;

	/**
	 * @param wireName the name the query uses
	 */
	PresenceMeasure(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return this.wireName;
	}
}
