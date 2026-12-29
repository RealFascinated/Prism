package cc.fascinated.prism.analytics.actor.service.maintenance;

import java.util.Map;
import java.util.UUID;

/**
 * Maps the partition names a stream uses in its events to the registered partitions of a project. The session core
 * calls this port only; the topology implementation supplies it, so the core never depends on any one topology.
 */
@FunctionalInterface
public interface PartitionResolver {

	/**
	 * Lists the names that belong to one partition. A name linked to several is left out.
	 *
	 * @param projectId the project the events were sent to
	 * @return the partition ID of each unambiguous name
	 */
	Map<String, UUID> routedNames(UUID projectId);
}
