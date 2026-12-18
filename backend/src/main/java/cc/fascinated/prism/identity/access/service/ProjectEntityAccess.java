package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;

/**
 * The outcome of a successful project access check that needs the managed project entity, for actions that change it.
 */
public record ProjectEntityAccess(ProjectRow project, ProjectRole role) {
}
