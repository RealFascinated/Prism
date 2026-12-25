package cc.fascinated.prism.analytics.actor.service.maintenance;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Maps the partition name a stream uses in its events to the registered partition of a project. The session core
 * calls this port only; the topology implementation supplies it, so the core never depends on any one topology.
 */
public interface PartitionResolver {

	/**
	 * Resolves several distinct stream-local partition names in one scoped lookup. A name linked to no partition or to
	 * more than one is left out of the result.
	 *
	 * @param projectId the project the event was sent to
	 * @param partitionNames the distinct names the stream used for partitions
	 * @return the partition ID for each unambiguous name, absent for unknown or ambiguous names
	 */
	Map<String, UUID> resolvePartitions(UUID projectId, Collection<String> partitionNames);
}
