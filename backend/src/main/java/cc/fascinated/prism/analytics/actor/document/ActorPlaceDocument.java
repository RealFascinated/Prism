package cc.fascinated.prism.analytics.actor.document;

/**
 * Everything known of an actor at one place, which is one row of {@code actor_history}.
 *
 * @param key      the place
 * @param days     the days it was seen there
 * @param sessions its sessions there
 */
public record ActorPlaceDocument(PlaceKey key, PlaceDays days, PlaceSessions sessions) {
	static ActorPlaceDocument empty(PlaceKey key) {
		return new ActorPlaceDocument(key, PlaceDays.NONE, PlaceSessions.NONE);
	}

	boolean isEmpty() {
		return days.size() == 0 && sessions.size() == 0;
	}

	boolean hasSameRow(ActorPlaceDocument other) {
		return days.hasSameValues(other.days) && (sessions == other.sessions || sessions.hasSameRow(other.sessions));
	}
}
