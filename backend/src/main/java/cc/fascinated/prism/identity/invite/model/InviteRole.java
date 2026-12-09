package cc.fascinated.prism.identity.invite.model;

import cc.fascinated.prism.tenancy.org.model.OrgRole;

/**
 * The org roles an invite can offer: ownership is never handed out by invite. Names match the {@code org_role} check
 * constraint of {@code invites}.
 */
public enum InviteRole {
	ADMIN,
	MEMBER;

	public OrgRole toOrgRole() {
		return OrgRole.valueOf(name());
	}
}
