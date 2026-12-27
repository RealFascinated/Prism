package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;

/**
 * A metric an actor query reports. Each metric belongs to one {@link ActorFamily}; a request mixes only metrics of one
 * family.
 */
public enum ActorMetric implements WireNamed {

	DAU("dau", ActorFamily.DAILY),
	WAU("wau", ActorFamily.DAILY),
	MAU("mau", ActorFamily.DAILY),
	STICKINESS("stickiness", ActorFamily.DAILY),
	NEW_ACTORS("new_actors", ActorFamily.DAILY),
	RETURNING_ACTORS("returning_actors", ActorFamily.DAILY),
	NEW_ENTRIES("new_entries", ActorFamily.DAILY),
	RETURNING_ENTRIES("returning_entries", ActorFamily.DAILY),
	FIRST_SEEN("first_seen", ActorFamily.OBSERVED),
	LAST_SEEN("last_seen", ActorFamily.OBSERVED),
	COHORT_SIZE("cohort_size", ActorFamily.COHORT),
	RETAINED_ACTORS("retained_actors", ActorFamily.COHORT),
	RETENTION("retention", ActorFamily.COHORT),
	CHURN("churn", ActorFamily.COHORT),
	SESSIONS("sessions", ActorFamily.SESSION),
	SESSION_STARTERS("starters", ActorFamily.SESSION),
	SESSIONS_PER_ACTOR("sessions_per_actor", ActorFamily.SESSION),
	AVG_SESSION_MS("avg_session_ms", ActorFamily.SESSION),
	MEDIAN_SESSION_MS("median_session_ms", ActorFamily.SESSION),
	CONNECTED_MS("connected_ms", ActorFamily.LIFECYCLE),
	ACTIVE_MS("active_ms", ActorFamily.LIFECYCLE),
	CCU("ccu", ActorFamily.LIFECYCLE),
	PCU("pcu", ActorFamily.LIFECYCLE);

	private final String wireName;
	private final ActorFamily family;

	/**
	 * @param wireName the name the query uses
	 * @param family   the query shape that computes the metric
	 */
	ActorMetric(String wireName, ActorFamily family) {
		this.wireName = wireName;
		this.family = family;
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
}
