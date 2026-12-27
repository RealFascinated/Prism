package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.tenancy.project.dto.lookup.ProjectSummary;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;

/**
 * The outcome of a successful project access check: the project and the role the caller effectively holds in it.
 */
public record ProjectAccess(ProjectSummary project, ProjectRole role) {
}
