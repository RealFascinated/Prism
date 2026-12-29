package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.document.LiveSessions.LiveSession;
import cc.fascinated.prism.analytics.actor.document.PlaceKey;
import cc.fascinated.prism.analytics.actor.document.PlaceSessions;
import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorSessionSql;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Reads how long actors were connected and active in the sessions they started in a window.
 */
@Component
public class ActorPlaytimeReader {

	private final QueryRunner queryRunner;
	private final LiveSessions liveSessions;
	private final QueryProperties queryProperties;

	public ActorPlaytimeReader(QueryRunner queryRunner, LiveSessions liveSessions, QueryProperties queryProperties) {
		this.queryRunner = queryRunner;
		this.liveSessions = liveSessions;
		this.queryProperties = queryProperties;
	}

	/**
	 * Reads the playtime of the plan's actors. Sessions whose start was not seen are left out, as the session totals leave
	 * them out, and a session still running is cut at the watermark.
	 *
	 * @param plan  the plan, which carries the scope, the window and maybe the one actor
	 * @param scan  the day bounds and pinned revision
	 * @param limit the most actors to return
	 * @return the actors with the longest connected time first and ties by id
	 */
	public List<ActorPlaytime> read(ActorPlan plan, ActorScan scan, int limit) {
		QueryResult<ClickHouseRow> rows = queryRunner.run(ActorSessionSql.playtime(plan, scan, limit,
			ActorSql.settings(queryProperties)));
		List<StartedSessions> started = rows.stream().map((row) -> StartedSessions.of(row, plan, scan)).toList();
		Map<OpenSession, Long> openActivity = openActivity(plan, scan.pins(), started.stream()
			.filter((sessions) -> !sessions.open.isEmpty()).map((sessions) -> sessions.actorId).toList());
		return started.stream().map((sessions) -> {
			long active = sessions.activeMs;
			for (long start : sessions.open) {
				active += openActivity.getOrDefault(new OpenSession(sessions.actorId, start), 0L);
			}
			return new ActorPlaytime(sessions.actorId, sessions.count, sessions.connectedMs,
				active == 0 && !sessions.reportsActivity ? null : active, sessions.firstSeenMs, sessions.lastSeenMs);
		}).toList();
	}

	/**
	 * What one actor's sessions of the window add up to. The active time of those that still run is not in the row.
	 */
	private static final class StartedSessions {
		private final String actorId;
		private final long connectedMs;
		private final List<Long> open = new ArrayList<>();
		private long count;
		private long activeMs;
		private boolean reportsActivity;
		private long firstSeenMs = Long.MAX_VALUE;
		private long lastSeenMs;

		private StartedSessions(ClickHouseRow row) {
			this.actorId = row.getString("actor_id");
			this.connectedMs = row.getLong("connected_ms");
		}

		private static StartedSessions of(ClickHouseRow row, ActorPlan plan, ActorScan scan) {
			StartedSessions sessions = new StartedSessions(row);
			long horizon = scan.receiptUntil().toEpochMilli();
			long from = UtcDays.startMillis(scan.firstReadDay());
			long until = Math.min(horizon, UtcDays.startMillis(scan.lastDay().plusDays(1)));
			long[] starts = row.getLongs("all_starts");
			long[] ends = row.getLongs("all_ends");
			long[] active = row.getLongs("all_active");
			List<?> flags = row.getList("all_flags");
			List<?> streams = row.getList("all_streams");
			for (int index = 0; index < starts.length; index++) {
				int flag = ((Number) flags.get(index)).intValue();
				String stream = streams.get(index).toString();
				boolean counts = starts[index] >= from && starts[index] < until && (flag & PlaceSessions.CENSORED) == 0
					&& (plan.streamId() == null || plan.streamId().equals(stream));
				if (!counts) {
					continue;
				}
				sessions.count++;
				sessions.activeMs += active[index];
				sessions.reportsActivity |= plan.activityStreamIds().contains(stream);
				sessions.firstSeenMs = Math.min(sessions.firstSeenMs, starts[index]);
				sessions.lastSeenMs = Math.max(sessions.lastSeenMs, Math.min(ends[index], horizon));
				if ((flag & PlaceSessions.LIVE) != 0) {
					sessions.open.add(starts[index]);
				}
			}
			return sessions;
		}
	}

	private Map<OpenSession, Long> openActivity(ActorPlan plan, ActorPins pins, List<String> actorIds) {
		if (actorIds.isEmpty()) {
			return Map.of();
		}
		PlaceKey place = plan.partitionValue() == null ? PlaceKey.WHOLE_ACTOR
			: new PlaceKey(PlaceKey.PARTITION, plan.partitionValue(), "");
		Map<OpenSession, Long> activity = new HashMap<>();
		for (LiveSession session : liveSessions.read(pins.build(), pins.revision(), actorIds)) {
			if (session.key().place().equals(place)) {
				activity.put(new OpenSession(session.actorId(), session.key().startedAt()),
					PlaceSessions.total(session.active(), 0, session.active().length / 2));
			}
		}
		return activity;
	}

	private record OpenSession(String actorId, long start) {
	}

	/**
	 * The sessions one actor started in the window, added up.
	 *
	 * @param actorId     the actor
	 * @param sessions    how many there are, at least one
	 * @param connectedMs how long the actor was connected in them
	 * @param activeMs    how long it was active, or {@code null} when no session is of a stream that reports it
	 * @param firstSeenMs when the first began, in epoch milliseconds
	 * @param lastSeenMs  when the last ended, or the watermark while one is open
	 */
	public record ActorPlaytime(String actorId, long sessions, long connectedMs, Long activeMs, long firstSeenMs,
		long lastSeenMs) {
	}
}
