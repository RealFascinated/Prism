package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.document.ActorPlaceDocument;
import cc.fascinated.prism.analytics.actor.document.DocumentStore.StoredActor;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.PlaceDays;
import cc.fascinated.prism.analytics.actor.document.PlaceKey;
import cc.fascinated.prism.analytics.actor.document.PlaceSessions;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Reads the sessions of one actor, over all partitions together and at each partition.
 */
@Component
public class PlayerSessionReader {

	private static final Comparator<Visit> NEWEST_FIRST =
		Comparator.comparingLong(Visit::joined).reversed().thenComparing(Visit::partition);

	private final QueryRunner queryRunner;
	private final DocumentStore documentStore;
	private final LiveSessions liveSessions;

	public PlayerSessionReader(QueryRunner queryRunner, DocumentStore documentStore, LiveSessions liveSessions) {
		this.queryRunner = queryRunner;
		this.documentStore = documentStore;
		this.liveSessions = liveSessions;
	}

	/**
	 * @param partition   the partition, empty for the actor's session over all of them
	 * @param joined      the start, in milliseconds since 1970
	 * @param ended       the end, or the watermark while the session runs
	 * @param streamId    the stream the connection was reported by, empty for a visit
	 * @param closeReason what ended it, as the API names it
	 * @param estimated   whether the end was not reported
	 * @param incomplete  whether the session may still grow
	 * @param connected   when the actor was connected, as start and end pairs
	 * @param active      when the actor was active, as start and end pairs
	 */
	record Visit(String partition, long joined, long ended, String streamId, String closeReason, boolean estimated,
		boolean incomplete, long[] connected, long[] active) {
	}

	/**
	 * What is stored of one actor.
	 *
	 * @param visits    the sessions, newest first
	 * @param seenHours the UTC hours with a join or heartbeat of the actor, as the seconds since 1970 they start at
	 */
	record History(List<Visit> visits, List<Long> seenHours) {
	}

	/**
	 * Reads the actor's sessions that touch a range. One whose start was not seen is left out.
	 *
	 * @param plan  the plan, which names the project, the kind and the actor
	 * @param scan  the day bounds and pinned revision
	 * @param from  the start of the range
	 * @param until the exclusive end of the range
	 * @return the sessions, and every hour the actor was seen in
	 * @throws cc.fascinated.prism.common.exception.ApiException 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	History read(ActorPlan plan, ActorScan scan, long from, long until) {
		ActorPins pins = scan.pins();
		List<String> actorIds = List.of(plan.actorId());
		List<ActorPlaceDocument> places = queryRunner
			.guarded(() -> documentStore.read(plan.projectId(), plan.kind(), pins, actorIds))
			.getOrDefault(plan.actorId(), StoredActor.NOTHING).places();
		Map<TrackedSession.Key, long[]> running = new HashMap<>();
		for (LiveSession session : liveSessions.read(pins.build(), pins.revision(), actorIds)) {
			running.put(session.key(), session.active());
		}
		long firstStart = UtcDays.startMillis(scan.scanFrom());
		long horizon = scan.receiptUntil().toEpochMilli();
		List<Visit> visits = new ArrayList<>();
		List<Long> seenHours = new ArrayList<>();
		for (ActorPlaceDocument place : places) {
			if (place.key().equals(PlaceKey.WHOLE_ACTOR)) {
				addHours(seenHours, place.days());
			}
			PlaceSessions sessions = place.sessions();
			for (int index = 0; place.key().scope() != PlaceKey.NAME && index < sessions.size(); index++) {
				long joined = sessions.starts()[index];
				long ended = Math.min(sessions.ends()[index], horizon);
				if ((sessions.flags()[index] & PlaceSessions.CENSORED) == 0 && joined >= firstStart && joined < until
					&& (ended > from || joined >= from)) {
					visits.add(visit(place.key(), sessions, index, ended, running));
				}
			}
		}
		visits.sort(NEWEST_FIRST);
		return new History(visits, seenHours);
	}

	private static void addHours(List<Long> seenHours, PlaceDays days) {
		for (int index = 0; index < days.size(); index++) {
			for (int hour = 0; hour < 24; hour++) {
				if ((days.hours()[index] & 1 << hour) != 0) {
					seenHours.add(TimeUnit.DAYS.toSeconds(days.days()[index]) + TimeUnit.HOURS.toSeconds(hour));
				}
			}
		}
	}

	private static Visit visit(PlaceKey place, PlaceSessions sessions, int index, long ended,
		Map<TrackedSession.Key, long[]> running) {
		boolean live = sessions.isLive(index);
		long joined = sessions.starts()[index];
		long[] connected = sessions.connectedOf(index);
		if (connected.length > 0) {
			connected[connected.length - 1] = Math.min(connected[connected.length - 1], ended);
		}
		return new Visit(place.partitionKey(), joined, ended, sessions.streams()[index],
			sessions.reasons()[index].name().toLowerCase(Locale.ROOT),
			(sessions.flags()[index] & PlaceSessions.ESTIMATED) != 0, live, connected,
			live ? running.getOrDefault(new TrackedSession.Key(place, joined), new long[0]) : sessions.activeOf(index));
	}
}
