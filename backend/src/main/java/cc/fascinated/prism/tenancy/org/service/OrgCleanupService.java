package cc.fascinated.prism.tenancy.org.service;

import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The background step that finishes deleting an org once all its projects are gone.
 */
@Service
public class OrgCleanupService {

	private final OrgRepository orgRepository;

	public OrgCleanupService(OrgRepository orgRepository) {
		this.orgRepository = orgRepository;
	}

	/**
	 * Removes an org marked for deletion, but only when it has no projects left, so its events are never orphaned.
	 *
	 * @param orgId the org
	 * @return {@code true} when nothing is left to do (the org is removed or was already gone), {@code false} while
	 * projects remain
	 */
	public boolean deleteOrgIfEmpty(UUID orgId) {
		if (!orgRepository.isDeletionRequested(orgId)) {
			return true;
		}
		return orgRepository.deleteRequestedOrgWithoutProjects(orgId) > 0;
	}
}
