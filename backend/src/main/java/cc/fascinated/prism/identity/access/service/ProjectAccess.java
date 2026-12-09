package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;

/**
 * The outcome of a successful project access check: the project and the role the caller effectively holds in it.
 */
public record ProjectAccess(ProjectRow project, ProjectRole role) {
}
