package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.engine.KindPlan;
import cc.fascinated.prism.analytics.actor.engine.KindPlan.Meaning;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Collects when and where the events of one actor say it was seen, until {@link ActorDocument#with} takes it in.
 */
public final class Observations {
	private static final int LAST_DAY = 0xFFFF;
	private static final long PLACE_BYTES = 300;
	private static final long DAY_BYTES = 90;

	private final Map<PlaceKey, Map<Integer, SeenDay>> places = new HashMap<>();
	private final Map<String, Long> touches = new HashMap<>();
	private int seenDays;
	private String lastPartition;
	private int lastDay = -1;
	private SeenDay lastOfActor;
	private SeenDay lastOfPartition;

	/**
	 * Takes in one event.
	 *
	 * @param plan  what the kind's events mean
	 * @param event an event of the actor that was not taken in before
	 */
	public void add(KindPlan plan, ActorEvent event) {
		Meaning meaning = plan.meaningOf(event);
		for (String dimension : meaning.touches()) {
			touches.merge(dimension, event.at(), Math::min);
		}
		long day = Math.floorDiv(event.at(), UtcDays.DAY_MILLIS);
		if (!meaning.isObservation() || day < 0 || day > LAST_DAY) {
			return;
		}
		int instant = (int) Math.floorMod(event.at(), UtcDays.DAY_MILLIS);
		String partition = event.text(plan.rules().partition());
		if (day != lastDay || partition == null || !partition.equals(lastPartition)) {
			lastDay = (int) day;
			lastPartition = partition;
			lastOfActor = seenOn(PlaceKey.WHOLE_ACTOR, lastDay);
			lastOfPartition = partition == null ? null : seenOn(new PlaceKey(PlaceKey.PARTITION, partition, ""), lastDay);
		}
		lastOfActor.add(instant, meaning.streams(), meaning.activity(), meaning.entry());
		if (lastOfPartition != null) {
			lastOfPartition.add(instant, meaning.streams(), meaning.activity(), meaning.entry());
		}
		String destination = meaning.partitionTo() == null ? null : event.text(meaning.partitionTo());
		if (destination != null) {
			seenOn(new PlaceKey(PlaceKey.NAME, destination, partition == null ? "" : partition), lastDay)
				.add(instant, meaning.streams(), meaning.activity(), meaning.entry());
		}
	}

	private SeenDay seenOn(PlaceKey place, int day) {
		return places.computeIfAbsent(place, (key) -> new HashMap<>()).computeIfAbsent(day, (key) -> {
			seenDays++;
			return new SeenDay();
		});
	}

	/**
	 * @return about how much memory the observations take
	 */
	public long bytes() {
		return PLACE_BYTES * places.size() + DAY_BYTES * seenDays;
	}

	Map<PlaceKey, Map<Integer, SeenDay>> places() {
		return places;
	}

	/**
	 * @param known the first touches as last read
	 * @return whether an event was added that can come before one of them
	 */
	public boolean changesTouches(Touches known) {
		return touches.entrySet().stream()
			.anyMatch((touch) -> !known.precede(Set.of(touch.getKey()), touch.getValue()));
	}

	/**
	 * Tells whether an event says nothing that a document does not already say.
	 *
	 * @param plan     what the kind's events mean
	 * @param event    an event of the actor
	 * @param document what is known of the actor
	 * @return whether the event need not be taken in
	 */
	public static boolean isKnown(KindPlan plan, ActorEvent event, ActorDocument document) {
		Meaning meaning = plan.meaningOf(event);
		if (meaning.entry() || !document.touches().precede(meaning.touches(), event.at())) {
			return false;
		}
		if (!meaning.isObservation()) {
			return true;
		}
		int day = (int) Math.floorDiv(event.at(), UtcDays.DAY_MILLIS);
		int instant = (int) Math.floorMod(event.at(), UtcDays.DAY_MILLIS);
		String partition = event.text(plan.rules().partition());
		String destination = meaning.partitionTo() == null ? null : event.text(meaning.partitionTo());
		return isKnown(document, PlaceKey.WHOLE_ACTOR, day, instant, meaning)
			&& (partition == null || isKnown(document, new PlaceKey(PlaceKey.PARTITION, partition, ""), day, instant, meaning))
			&& (destination == null || isKnown(document,
				new PlaceKey(PlaceKey.NAME, destination, partition == null ? "" : partition), day, instant, meaning));
	}

	private static boolean isKnown(ActorDocument document, PlaceKey key, int day, int instant, Meaning meaning) {
		ActorPlaceDocument place = document.place(key);
		boolean seen = meaning.streams() != 0;
		return place != null && place.days().knows(day, seen ? instant : -1, seen ? SeenDay.hourOf(instant) : 0,
			meaning.streams(), meaning.activity());
	}
}
