package cc.fascinated.prism.analytics.query.compiler.actor.session;

import cc.fascinated.prism.analytics.actor.tile.DocumentTiles;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import java.util.List;

/**
 * A distribution an actors query computes from the sessions of one actor kind. Each measure has one statement, and the
 * bucket edges of a duration measure are fixed here, so a request cannot choose how many buckets it gets.
 */
public enum ActorDistributionMeasure implements WireNamed {

	FIRST_SESSION_MS_BUCKETS("first_session_ms_buckets"),
	EARLY_DROPOFF("early_dropoff"),
	SECOND_SESSION_GAP_MS("second_session_gap_ms"),
	PLAYTIME_MS_BUCKETS("playtime_ms_buckets"),
	ACTIVITY_GRID("activity_grid"),
	EVENT_COUNT_PER_ACTOR_BUCKETS("event_count_per_actor_buckets"),
	EVENT_STREAK_DAYS_BUCKETS("event_streak_days_buckets");

	private final String wireName;

	ActorDistributionMeasure(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return this.wireName;
	}

	/**
	 * Lower edges of the buckets, in milliseconds and ascending. Bucket {@code i} covers {@code [edges[i], edges[i + 1])},
	 * and the last bucket is open-ended. The first edge is zero, so every duration falls in a bucket.
	 *
	 * @return the edges, empty for a measure that reports no buckets
	 */
	public List<Long> edges() {
		return switch (this) {
			case FIRST_SESSION_MS_BUCKETS -> DocumentTiles.FIRST_SESSION_EDGES;
			case SECOND_SESSION_GAP_MS -> List.of(0L, 300_000L, 1_800_000L, 3_600_000L, 21_600_000L, 86_400_000L);
			case PLAYTIME_MS_BUCKETS -> List.of(0L, 300_000L, 900_000L, 1_800_000L, 3_600_000L, 7_200_000L, 14_400_000L,
				28_800_000L);
			case EVENT_COUNT_PER_ACTOR_BUCKETS -> List.of(1L, 2L, 3L, 6L, 11L, 31L);
			case EVENT_STREAK_DAYS_BUCKETS -> List.of(1L, 2L, 4L, 8L, 15L, 31L);
			case EARLY_DROPOFF, ACTIVITY_GRID -> List.of();
		};
	}

	/**
	 * @return whether the measure counts one named event, so the request must name it
	 */
	public boolean perEvent() {
		return this == EVENT_COUNT_PER_ACTOR_BUCKETS || this == EVENT_STREAK_DAYS_BUCKETS;
	}
}
