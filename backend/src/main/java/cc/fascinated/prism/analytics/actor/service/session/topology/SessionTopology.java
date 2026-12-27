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
	 * Builds the published sessions of one actor.
	 *
	 * @param projectId the project the actor belongs to, for lookups the topology needs
	 * @param rules the kind's rules
	 * @param results one replay result per stream of the kind, or one result for an inactivity kind
	 * @return the sessions at every scope the topology publishes, ordered by start
	 */
	List<SessionInterval> build(UUID projectId, ActorRules rules, List<SessionReplay.Result> results);
}
