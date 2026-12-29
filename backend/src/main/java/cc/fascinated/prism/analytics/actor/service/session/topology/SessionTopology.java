package cc.fascinated.prism.analytics.actor.service.session.topology;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval;
import cc.fascinated.prism.analytics.actor.service.session.replay.SessionReplay;
import java.util.List;
import java.util.UUID;

/**
 * Turns one actor's per-stream replays into the sessions that publication stores at each scope. A kind's topology
 * decides how its streams combine and which scopes count; the replay itself knows nothing about that.
 */
public interface SessionTopology {

	/**
	 * The id a project pack declares to select this topology.
	 *
	 * @return the topology id, unique across the application
	 */
	String id();

	default boolean supports(ActorRules rules) {
		return true;
	}

	/**
	 * Tells whether the stored sessions show for every stream, and every partition a stream is replayed by, that the actor
	 * was there before. They do not when sessions at different partitions are only stored put together.
	 *
	 * @return {@code true} when a stream and partition without a stored session never had one
	 */
	default boolean storesEveryTrack() {
		return false;
	}

	/**
	 * Gives the topology for replaying one kind many times. What it looks up stays the same until the kind is rebuilt, so
	 * the answers may be remembered.
	 *
	 * @return this topology, or one that remembers its lookups
	 */
	default SessionTopology forOneKind() {
		return this;
	}

	/**
	 * Builds the published sessions of one actor.
	 *
	 * @param projectId the project the actor belongs to, for lookups the topology needs
	 * @param rules the kind's rules
	 * @param results one replay result per stream of the kind, or one result for an inactivity kind
	 * @return the sessions at every scope the topology publishes, ordered by start
	 */
	List<SessionInterval> build(UUID projectId, ActorRules rules, List<SessionReplay.Result> results);
}
