package cc.fascinated.prism.tenancy.project.repository;

import cc.fascinated.prism.tenancy.project.dto.ProjectAccessLookup;
import java.util.Optional;
import java.util.UUID;

public interface ProjectAccessLookupQuery {

	/**
	 * Reads a project's access facts as one row without loading any entity or opening a transaction. The query applies
	 * the same hidden-row rules as the entities: a project or org whose deletion was requested is not found.
	 *
	 * @param projectId the project
	 * @param userId the caller
	 * @return the lookup, empty when the project is missing or hidden
	 */
	Optional<ProjectAccessLookup> findAccessLookup(UUID projectId, UUID userId);
}
