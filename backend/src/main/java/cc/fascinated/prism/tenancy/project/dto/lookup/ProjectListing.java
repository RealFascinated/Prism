package cc.fascinated.prism.tenancy.project.dto.lookup;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;

/**
 * A project with its org name and the facts that decide a user's role in it, read in one query.
 *
 * @param project the project as stored
 * @param orgName the name of the project's org
 * @param orgRole the user's role in the org, {@code null} for a non-member
 * @param projectRole the user's explicit role in the project, {@code null} when not added to it
 * @param systemOrg whether the org is the instance-owned one
 * @param userRole the user's instance-level role
 */
public record ProjectListing(ProjectRow project, String orgName, @OptionalProperty OrgRole orgRole, @OptionalProperty ProjectRole projectRole,
	boolean systemOrg, UserRole userRole) {
}
