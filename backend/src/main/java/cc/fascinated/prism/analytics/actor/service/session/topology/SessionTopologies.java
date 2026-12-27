package cc.fascinated.prism.analytics.actor.service.session.topology;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/**
 * The session topologies the server offers, keyed by the id a pack declares. Built once at startup from every
 * {@link SessionTopology} bean, so two topologies with the same id stop the application from starting.
 */
@Component
public class SessionTopologies {

	private final Map<String, SessionTopology> topologiesById = new TreeMap<>();

	/**
	 * Indexes the topologies by id.
	 *
	 * @param topologies every topology bean
	 * @throws IllegalStateException when two topologies share an id
	 */
	public SessionTopologies(List<SessionTopology> topologies) {
		for (SessionTopology topology : topologies) {
			if (topologiesById.put(topology.id(), topology) != null) {
				throw new IllegalStateException("Session topology " + topology.id() + " is registered twice");
			}
		}
	}

	/**
	 * Lists the ids a pack may declare.
	 *
	 * @return the topology ids, never empty
	 */
	public Set<String> ids() {
		return Set.copyOf(topologiesById.keySet());
	}

	/**
	 * Returns the topology a pack declared.
	 *
	 * @param id the topology id from a pack
	 * @return the topology with that id
	 * @throws IllegalArgumentException when no topology has that id
	 */
	public SessionTopology require(String id) {
		SessionTopology topology = topologiesById.get(id);
		if (topology == null) {
			throw new IllegalArgumentException("Unknown session topology " + id);
		}
		return topology;
	}

	public SessionTopology forRules(String id, ActorRules rules) {
		SessionTopology topology = require(id);
		return topology.supports(rules) ? topology : require("default");
	}
}
