package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.TrackedSession.Key;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Everything known of one actor. A change gives a new document that shares every place it leaves alone, so what changed
 * is found by comparing references.
 */
public final class ActorDocument {
	private static final long PLACE_BYTES = 500;

	private final String actorId;
	private final TreeMap<PlaceKey, ActorPlaceDocument> places;
	private final Touches touches;

	private ActorDocument(String actorId, TreeMap<PlaceKey, ActorPlaceDocument> places, Touches touches) {
		this.actorId = actorId;
		this.places = places;
		this.touches = touches;
	}

	/**
	 * @param actorId an actor nothing is known of
	 * @return its document
	 */
	public static ActorDocument empty(String actorId) {
		return new ActorDocument(actorId, new TreeMap<>(), Touches.NONE);
	}

	/**
	 * Puts an actor together from what is stored of it.
	 *
	 * @param actorId the actor
	 * @param stored  its places
	 * @param running its running sessions with the active time the places leave out
	 * @param touches its first touches
	 * @return the actor
	 */
	public static ActorDocument of(String actorId, List<ActorPlaceDocument> stored, List<LiveSession> running,
		Touches touches) {
		if (stored.isEmpty() && touches.first().isEmpty()) {
			return empty(actorId);
		}
		Map<PlaceKey, Map<Long, long[]>> activity = new HashMap<>();
		running.forEach((session) -> activity.computeIfAbsent(session.key().place(), (place) -> new HashMap<>())
			.put(session.key().startedAt(), session.active()));
		TreeMap<PlaceKey, ActorPlaceDocument> places = new TreeMap<>();
		for (ActorPlaceDocument place : stored) {
			Map<Long, long[]> active = activity.get(place.key());
			places.put(place.key(), active == null ? place
				: new ActorPlaceDocument(place.key(), place.days(), place.sessions().withActivity(active)));
		}
		return new ActorDocument(actorId, places, touches);
	}

	public String actorId() {
		return actorId;
	}

	public Collection<ActorPlaceDocument> places() {
		return places.values();
	}

	public Touches touches() {
		return touches;
	}

	/**
	 * @param key a place
	 * @return what is known of the actor there, or {@code null}
	 */
	public ActorPlaceDocument place(PlaceKey key) {
		return places.get(key);
	}

	/**
	 * @return the actor's sessions at every place, in the order they began
	 */
	public List<TrackedSession> sessions() {
		List<TrackedSession> sessions = new ArrayList<>();
		for (ActorPlaceDocument place : places.values()) {
			for (int index = 0; index < place.sessions().size(); index++) {
				sessions.add(place.sessions().get(place.key(), index));
			}
		}
		sessions.sort((first, second) -> Long.compare(first.key().startedAt(), second.key().startedAt()));
		return sessions;
	}

	/**
	 * Takes in changes of its sessions.
	 *
	 * @param changed the sessions that are new or different
	 * @param removed the sessions that no longer exist
	 * @return the changed document
	 */
	public ActorDocument with(Collection<TrackedSession> changed, Collection<Key> removed) {
		if (changed.isEmpty() && removed.isEmpty()) {
			return this;
		}
		Map<PlaceKey, TreeMap<Long, TrackedSession>> replaced = new HashMap<>();
		removed.forEach((key) -> replaced.computeIfAbsent(key.place(), (place) -> new TreeMap<>()).put(key.startedAt(), null));
		changed.forEach((session) -> replaced.computeIfAbsent(session.key().place(), (place) -> new TreeMap<>())
			.put(session.key().startedAt(), session));
		TreeMap<PlaceKey, ActorPlaceDocument> next = new TreeMap<>(places);
		replaced.forEach((key, sessions) -> {
			ActorPlaceDocument before = next.getOrDefault(key, ActorPlaceDocument.empty(key));
			put(next, new ActorPlaceDocument(key, before.days(), before.sessions().with(key, sessions)));
		});
		return new ActorDocument(actorId, next, touches);
	}

	/**
	 * Takes in what events said about the days of the actor.
	 *
	 * @param observations what was seen in addition
	 * @param floorDay     the oldest day that is kept
	 * @return the changed document, or this when nothing is new
	 */
	public ActorDocument with(Observations observations, int floorDay) {
		TreeMap<PlaceKey, ActorPlaceDocument> next = null;
		for (Map.Entry<PlaceKey, Map<Integer, SeenDay>> seen : observations.places().entrySet()) {
			ActorPlaceDocument before = places.getOrDefault(seen.getKey(), ActorPlaceDocument.empty(seen.getKey()));
			PlaceDays days = before.days();
			for (Map.Entry<Integer, SeenDay> day : new TreeMap<>(seen.getValue()).entrySet()) {
				if (day.getKey() >= floorDay) {
					days = days.with(day.getKey(), day.getValue());
				}
			}
			if (days != before.days()) {
				next = next == null ? new TreeMap<>(places) : next;
				next.put(seen.getKey(), new ActorPlaceDocument(seen.getKey(), days, before.sessions()));
			}
		}
		return next == null ? this : new ActorDocument(actorId, next, touches);
	}

	/**
	 * @param newTouches the actor's first touches
	 * @return the document with them, or this when they are the same
	 */
	public ActorDocument with(Touches newTouches) {
		return touches.equals(newTouches) ? this : new ActorDocument(actorId, places, newTouches);
	}

	/**
	 * Lets go of what retention has reached: days before a day and sessions that ended before it.
	 *
	 * @param floorDay the oldest day that is kept
	 * @return the document without them, or this when there are none
	 */
	public ActorDocument from(int floorDay) {
		long floorMs = TimeUnit.DAYS.toMillis(floorDay);
		TreeMap<PlaceKey, ActorPlaceDocument> next = null;
		for (ActorPlaceDocument place : places.values()) {
			PlaceDays days = place.days().from(floorDay);
			PlaceSessions sessions = place.sessions().from(place.key(), floorMs);
			if (days != place.days() || sessions != place.sessions()) {
				next = next == null ? new TreeMap<>(places) : next;
				put(next, new ActorPlaceDocument(place.key(), days, sessions));
			}
		}
		return next == null ? this : new ActorDocument(actorId, next, touches);
	}

	private static void put(TreeMap<PlaceKey, ActorPlaceDocument> places, ActorPlaceDocument place) {
		if (place.isEmpty()) {
			places.remove(place.key());
		} else {
			places.put(place.key(), place);
		}
	}

	/**
	 * @return about how much memory the document takes, without its first touches
	 */
	public long bytes() {
		long bytes = 0;
		for (ActorPlaceDocument place : places.values()) {
			bytes += PLACE_BYTES + place.days().bytes() + place.sessions().bytes();
		}
		return bytes;
	}

	/**
	 * @return the first day the actor entered the project, or {@link #NEVER}
	 */
	public int firstEntry() {
		ActorPlaceDocument whole = places.get(PlaceKey.WHOLE_ACTOR);
		if (whole != null) {
			for (int index = 0; index < whole.days().size(); index++) {
				if (whole.days().entries()[index] > 0) {
					return whole.days().days()[index];
				}
			}
		}
		return NEVER;
	}

	/** Stored in place of a day that does not exist. */
	public static final int NEVER = 0xFFFF;
}
