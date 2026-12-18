package cc.fascinated.prism.identity.access.service;

import cc.fascinated.prism.tenancy.org.model.OrgRole;
import java.util.Set;

/**
 * An action on an organisation and the org roles allowed to do it. Adding an action is one constant here.
 */
public enum OrgPermission {

	/** Read the org and its member list. */
	VIEW(Set.of(OrgRole.OWNER, OrgRole.ADMIN, OrgRole.MEMBER)),
	/** Change the org's name and slug. */
	EDIT_SETTINGS(Set.of(OrgRole.OWNER, OrgRole.ADMIN)),
	/** Change or remove other members; which targets and roles are allowed is decided by {@link AccessService}. */
	MANAGE_MEMBERS(Set.of(OrgRole.OWNER, OrgRole.ADMIN)),
	/** Create projects and see every project of the org; also makes the holder an admin of each of them. */
	MANAGE_PROJECTS(Set.of(OrgRole.OWNER, OrgRole.ADMIN)),
	/** Read the org's audit log. */
	VIEW_AUDIT_LOG(Set.of(OrgRole.OWNER, OrgRole.ADMIN)),
	/** Delete the org with all its projects and events. */
	DELETE(Set.of(OrgRole.OWNER));

	private final Set<OrgRole> grantedTo;

	OrgPermission(Set<OrgRole> grantedTo) {
		this.grantedTo = grantedTo;
	}

	/**
	 * Lists the org roles that hold this permission.
	 *
	 * @return the roles, for queries that filter by them in SQL
	 */
	public Set<OrgRole> grantedTo() {
		return grantedTo;
	}

	public boolean isGrantedTo(OrgRole role) {
		return grantedTo.contains(role);
	}
}
