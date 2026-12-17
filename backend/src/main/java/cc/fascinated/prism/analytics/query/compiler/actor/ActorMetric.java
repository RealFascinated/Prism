package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.query.compiler.shared.WireNamed;

/**
 * A metric an actor query reports. Each metric belongs to one {@link ActorFamily}; a request mixes only metrics of one
 * family.
 */
public enum ActorMetric implements WireNamed {

	DAU("dau", ActorFamily.DAILY, true),
	WAU("wau", ActorFamily.DAILY, true),
	MAU("mau", ActorFamily.DAILY, true),
	STICKINESS("stickiness", ActorFamily.DAILY, true),
	NEW_ACTORS("new_actors", ActorFamily.DAILY, true),
	RETURNING_ACTORS("returning_actors", ActorFamily.DAILY, true),
	NEW_ENTRIES("new_entries", ActorFamily.DAILY, true),
	RETURNING_ENTRIES("returning_entries", ActorFamily.DAILY, true),
	FIRST_SEEN("first_seen", ActorFamily.DAILY, false),
	LAST_SEEN("last_seen", ActorFamily.DAILY, false),
	COHORT_SIZE("cohort_size", ActorFamily.COHORT, true),
	RETAINED_ACTORS("retained_actors", ActorFamily.COHORT, true),
	RETENTION("retention", ActorFamily.COHORT, true),
	CHURN("churn", ActorFamily.COHORT, true),
	SESSIONS("sessions", ActorFamily.SESSION, true),
	SESSION_STARTERS("starters", ActorFamily.SESSION, true),
	SESSIONS_PER_ACTOR("sessions_per_actor", ActorFamily.SESSION, true),
	AVG_SESSION_MS("avg_session_ms", ActorFamily.SESSION, true),
	MEDIAN_SESSION_MS("median_session_ms", ActorFamily.SESSION, true),
	CONNECTED_MS("connected_ms", ActorFamily.LIFECYCLE, true),
	ACTIVE_MS("active_ms", ActorFamily.LIFECYCLE, true),
	CCU("ccu", ActorFamily.LIFECYCLE, true),
	PCU("pcu", ActorFamily.LIFECYCLE, true);

	private final String wireName;
	private final ActorFamily family;
	private final boolean available;

	/**
	 * @param wireName  the name the query uses
	 * @param family    the query shape that computes the metric
	 * @param available {@code false} for a metric the query path does not compute yet; it is rejected with a message
	 */
	ActorMetric(String wireName, ActorFamily family, boolean available) {
		this.wireName = wireName;
		this.family = family;
		this.available = available;
	}

	@Override
	public String wireName() {
		return this.wireName;
	}

	/**
	 * @return the query shape that computes this metric
	 */
	public ActorFamily family() {
		return this.family;
	}

	/**
	 * @return whether a query may name this metric yet
	 */
	public boolean available() {
		return this.available;
	}
}
