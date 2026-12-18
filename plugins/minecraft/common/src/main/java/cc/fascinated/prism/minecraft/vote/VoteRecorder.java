package cc.fascinated.prism.minecraft.vote;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Turns the votes a vote plugin reports into {@code player.vote} points, and counts the votes it cannot record. The vote
 * sites send no unique vote ID, so a repeated callback is recorded again and never deduplicated here.
 */
public final class VoteRecorder {

	private static final String POINT_NAME = "player.vote";
	private static final String ACTOR_KIND = "player";
	private static final String LAYER_KEY = "layer";
	private static final String LAYER_VALUE = "backend";

	private final Function<String, Optional<UUID>> playerIdResolver;
	private final Predicate<Point> queue;
	private final AtomicLong received = new AtomicLong();
	private final AtomicLong recorded = new AtomicLong();
	private final AtomicLong skippedUnknownPlayer = new AtomicLong();
	private final AtomicLong skippedInvalidSite = new AtomicLong();

	/**
	 * Creates the recorder.
	 *
	 * @param playerIdResolver finds the player's UUID from the name the vote carries, or empty when the player is unknown
	 * @param queue sends a point to Prism, returning false when the point was not queued
	 */
	public VoteRecorder(Function<String, Optional<UUID>> playerIdResolver, Predicate<Point> queue) {
		this.playerIdResolver = playerIdResolver;
		this.queue = queue;
	}

	/**
	 * Records one vote, or counts it as skipped when its site or player cannot be matched. The vote's receipt time is the
	 * time the point is queued.
	 *
	 * @param reportedSite the site name the vote plugin reported
	 * @param username the voting player's name exactly as the vote carries it
	 */
	public void record(String reportedSite, String username) {
		received.incrementAndGet();
		Optional<String> site = VoteSiteName.normalize(reportedSite);
		if (site.isEmpty()) {
			skippedInvalidSite.incrementAndGet();
			return;
		}
		Optional<UUID> playerId = username == null ? Optional.empty() : playerIdResolver.apply(username);
		if (playerId.isEmpty()) {
			skippedUnknownPlayer.incrementAndGet();
			return;
		}
		Map<String, Object> properties = Map.of(
			LAYER_KEY, LAYER_VALUE,
			ActorLifecycle.PLAYER_UUID_KEY, playerId.get().toString(),
			"player_name", username,
			"site", site.get()
		);
		Point point = new Point(POINT_NAME, null, properties, new Actor(ACTOR_KIND, playerId.get().toString()));
		if (queue.test(point)) {
			recorded.incrementAndGet();
		}
	}

	/**
	 * Returns the counts since this recorder was created.
	 *
	 * @return the current counts, with the vote plugin marked as installed
	 */
	public VoteTally tally() {
		return new VoteTally(true, received.get(), recorded.get(), skippedUnknownPlayer.get(), skippedInvalidSite.get());
	}
}
