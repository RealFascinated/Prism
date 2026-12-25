import type { components } from "@/api/schema"

type Schemas = components["schemas"]

export type InviteOrgRole = Schemas["CreateInviteRequest"]["orgRole"]
export type ProjectGrantRole = Schemas["ProjectGrantRequest"]["role"]
export const projectRoles = ["VIEWER", "EDITOR", "ADMIN"] as const

/** Project id to the role the invitee gets there; a project missing from the map gets no access. */
export type ProjectAccess = Partial<Record<string, ProjectGrantRole>>

/** The grants to send with an invite. Admins already reach every project, so an Admin invite never carries any. */
export function toProjectGrants(
	orgRole: InviteOrgRole,
	access: ProjectAccess
): Schemas["ProjectGrantRequest"][] {
	if (orgRole === "ADMIN") {
		return []
	}
	return Object.entries(access).flatMap(([projectId, role]) =>
		role === undefined ? [] : [{ projectId, role }]
	)
}

/** Where the invite link sends a visitor back to after they log in. */
export function acceptInvitePath(token: string): string {
	return `/accept-invite?token=${encodeURIComponent(token)}`
}
