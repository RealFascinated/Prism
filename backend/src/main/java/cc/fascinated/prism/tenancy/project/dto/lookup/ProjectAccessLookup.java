package cc.fascinated.prism.tenancy.project.dto.lookup;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.time.Instant;
import java.util.UUID;

/**
 * Everything an access decision on one project needs, read as scalar columns in a single query so no entity is loaded.
 *
 * @param id the project id
 * @param orgId the project's org
 * @param slug the project slug
 * @param name the project name
 * @param type the project type slug
 * @param retentionDays days of events the project keeps
 * @param createdAt when the project was created
 * @param archivedAt when the project was archived, or {@code null}
 * @param iconUpdatedAt when the icon was last changed, or {@code null}
 * @param orgRole the caller's role in the project's org, {@code null} for a non-member
 * @param projectRole the caller's explicit role in the project, {@code null} when not added to it
 * @param systemOrg whether the project's org is the instance-owned one
 * @param userRole the caller's instance-level role, {@code null} when the caller does not exist
 */
public record ProjectAccessLookup(UUID id, UUID orgId, String slug, String name, String type, int retentionDays,
	Instant createdAt, Instant archivedAt, Instant iconUpdatedAt, @OptionalProperty OrgRole orgRole,
	@OptionalProperty ProjectRole projectRole, boolean systemOrg, @OptionalProperty UserRole userRole) {

	/**
	 * Returns the project columns as the read-only summary the access check hands to callers.
	 */
	public ProjectSummary project() {
		return new ProjectSummary(this.id, this.orgId, this.slug, this.name, this.type, this.retentionDays,
			this.createdAt, this.archivedAt, this.iconUpdatedAt);
	}
}
