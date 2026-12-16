package cc.fascinated.prism.analytics.pack.service;

import cc.fascinated.prism.analytics.pack.dto.ProjectPackResponse;
import cc.fascinated.prism.analytics.pack.dto.ProjectTypeResponse;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serves the project type catalogue and the pack of one project. The pack is read from the project's stored type, so
 * the answer follows the project and never another project's data.
 */
@Service
public class PackService {

	private final PackRegistry packRegistry;
	private final AccessService accessService;

	public PackService(PackRegistry packRegistry, AccessService accessService) {
		this.packRegistry = packRegistry;
		this.accessService = accessService;
	}

	/**
	 * Lists the project types a user can pick from.
	 *
	 * @return the types with their labels
	 */
	@Transactional(readOnly = true)
	public List<ProjectTypeResponse> listTypes() {
		return packRegistry.list().stream().map(ProjectTypeResponse::of).toList();
	}

	/**
	 * Reads the pack of a project the user can view.
	 *
	 * @param userId the acting user
	 * @param projectId the project whose type decides the pack
	 * @return the pack's pages, presets and event and metric descriptors
	 */
	@Transactional(readOnly = true)
	public ProjectPackResponse getProjectPack(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return ProjectPackResponse.of(packRegistry.require(access.project().getType()));
	}
}
