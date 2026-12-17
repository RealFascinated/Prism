package cc.fascinated.prism.analytics.actor.service.maintenance;

import java.util.Optional;
import java.util.UUID;

/**
 * Maps the partition name a stream uses in its events to the registered partition of a project. The session core
 * calls this port only; the topology implementation supplies it, so the core never depends on any one topology.
 */
public interface PartitionResolver {

	/**
	 * Resolves a stream-local partition name to a registered partition.
	 *
	 * @param projectId the project the event was sent to
	 * @param partitionName the name the stream uses for the partition
	 * @return the partition ID, or empty when no partition matches or the name is ambiguous
	 */
	Optional<UUID> resolvePartition(UUID projectId, String partitionName);
}
