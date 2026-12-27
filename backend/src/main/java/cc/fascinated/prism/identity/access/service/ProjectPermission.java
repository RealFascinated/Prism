package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.util.Set;

/**
 * An action on a project and the project roles allowed to do it. Org owners and admins hold the project admin role
 * on every project of their org. Adding an action is one constant here.
 */
public enum ProjectPermission {

	/** Read the project, its members and its dashboards. */
	VIEW(Set.of(ProjectRole.VIEWER, ProjectRole.EDITOR, ProjectRole.ADMIN)),
	/** Create and change dashboards and event or property definitions. */
	EDIT_DEFINITIONS(Set.of(ProjectRole.EDITOR, ProjectRole.ADMIN)),
	/** Change the project's name, slug and retention. */
	EDIT_SETTINGS(Set.of(ProjectRole.ADMIN)),
	/** Add, change and remove project members. */
	MANAGE_MEMBERS(Set.of(ProjectRole.ADMIN)),
	/** Create, list and revoke API keys. */
	MANAGE_API_KEYS(Set.of(ProjectRole.ADMIN)),
	/** Archive and unarchive the project. */
	ARCHIVE(Set.of(ProjectRole.ADMIN)),
	/** Delete an archived project and all its events, or wipe a project's stored data. */
	DELETE(Set.of(ProjectRole.ADMIN));

	private final Set<ProjectRole> grantedTo;

	ProjectPermission(Set<ProjectRole> grantedTo) {
		this.grantedTo = grantedTo;
	}

	public boolean isGrantedTo(ProjectRole role) {
		return grantedTo.contains(role);
	}
}
