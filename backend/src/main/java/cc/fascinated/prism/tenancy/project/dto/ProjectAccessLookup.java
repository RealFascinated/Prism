package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;

/**
 * Everything an access decision on one project needs, read in a single query.
 *
 * @param project the project as stored; callers change it through this row
 * @param orgRole the caller's role in the project's org, {@code null} for a non-member
 * @param projectRole the caller's explicit role in the project, {@code null} when not added to it
 * @param systemOrg whether the project's org is the instance-owned one
 * @param userRole the caller's instance-level role, {@code null} when the caller does not exist
 */
public record ProjectAccessLookup(ProjectRow project, @OptionalProperty OrgRole orgRole, @OptionalProperty ProjectRole projectRole, boolean systemOrg,
	@OptionalProperty UserRole userRole) {
}
