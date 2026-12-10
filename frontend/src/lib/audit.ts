import type { components } from "@/api/schema"
import { resolveTimeRange, type TimeRange } from "@/lib/time-range"

export type AuditEvent = components["schemas"]["AuditEventResponse"]

export const auditCategories = {
	all: { label: "All activity", prefix: undefined },
	signIn: { label: "Sign-in", prefix: "user.login" },
	security: { label: "Security", prefix: "two_factor" },
	members: { label: "Members", prefix: "org.member" },
	invites: { label: "Invites", prefix: "invite" },
	projects: { label: "Projects", prefix: "project" },
	apiKeys: { label: "API keys", prefix: "api_key" },
	dashboards: { label: "Dashboards", prefix: "dashboard" },
} as const

export type AuditCategory = keyof typeof auditCategories

export const auditCategoryOptions = Object.fromEntries(
	Object.entries(auditCategories).map(([key, category]) => [
		key,
		category.label,
	])
) as Record<AuditCategory, string>

export type AuditFilters = {
	action?: string
	actor?: string
	project?: string
	range: TimeRange
}

export const auditPageSize = 50

/** The query string of one audit page; relative range ends are resolved at `now`, so each page is fetched against the current time. */
export function auditQueryParams(
	filters: AuditFilters,
	now: Date,
	cursor: string | undefined
) {
	const resolved = resolveTimeRange(filters.range, now)
	return {
		action: filters.action,
		actor: filters.actor,
		project: filters.project,
		from: resolved?.from.toISOString(),
		to: resolved?.to.toISOString(),
		cursor,
		limit: auditPageSize,
	}
}

const detailLabels: Record<string, string> = {
	name: "Name",
	slug: "Slug",
	email: "Email",
	role: "Role",
	previous_role: "Previous role",
	kind: "Kind",
	key_prefix: "Key prefix",
	reason: "Reason",
	method: "Method",
}

/** The detail fields of an event as text pairs; anything that is not a plain value is skipped. */
export function auditDetailEntries(
	detail: unknown
): { key: string; label: string; value: string }[] {
	if (typeof detail !== "object" || detail === null || Array.isArray(detail)) {
		return []
	}
	return Object.entries(detail).flatMap(([key, value]) => {
		if (
			typeof value !== "string" &&
			typeof value !== "number" &&
			typeof value !== "boolean"
		) {
			return []
		}
		return [
			{ key, label: detailLabels[key] ?? humanize(key), value: String(value) },
		]
	})
}

function humanize(text: string) {
	const spaced = text.replaceAll(/[._]+/g, " ").trim()
	return spaced.charAt(0).toUpperCase() + spaced.slice(1)
}

function field(detail: unknown, key: string): string | undefined {
	if (typeof detail !== "object" || detail === null) {
		return undefined
	}
	const value = (detail as Record<string, unknown>)[key]
	return typeof value === "string" && value !== "" ? value : undefined
}

function lower(text: string | undefined) {
	return text?.toLowerCase()
}

/** Joins the parts that exist, so a missing detail never leaves a dangling word. */
function sentence(...parts: (string | undefined)[]) {
	return parts.filter(Boolean).join(" ")
}

/** The label for an event: "Changed role of a@b.c from member to admin". Unknown actions are shown as readable text. */
export function describeAuditEvent(event: AuditEvent): string {
	const detail = event.detail
	const name = field(detail, "name")
	const email = field(detail, "email")
	const role = lower(field(detail, "role"))
	const previousRole = lower(field(detail, "previous_role"))
	const keyPrefix = field(detail, "key_prefix")

	switch (event.action) {
		case "user.login":
			return "Signed in"
		case "user.login_failed":
			return "Failed sign-in"
		case "user.password_reset":
			return "Reset password"
		case "user.email_verified":
			return "Verified email"
		case "two_factor.enabled":
			return "Turned on two-factor authentication"
		case "two_factor.disabled":
			return "Turned off two-factor authentication"
		case "two_factor.reset":
			return "Reset two-factor authentication"
		case "org.created":
			return sentence("Created organisation", name)
		case "org.deleted":
			return sentence("Deleted organisation", name)
		case "org.member_role_changed":
			return sentence(
				"Changed role of",
				email ?? "a member",
				previousRole && `from ${previousRole}`,
				role && `to ${role}`
			)
		case "org.member_removed":
			return sentence("Removed", email ?? "a member", "from the organisation")
		case "org.member_left":
			return "Left the organisation"
		case "invite.created":
			return sentence("Invited", email, role && `as ${role}`)
		case "invite.revoked":
			return sentence("Revoked invite for", email)
		case "invite.accepted":
			return sentence("Accepted invite", email && `for ${email}`)
		case "project.created":
			return sentence("Created project", name)
		case "project.deleted":
			return sentence("Deleted project", name)
		case "project.archived":
			return sentence("Archived project", name)
		case "project.unarchived":
			return sentence("Unarchived project", name)
		case "project.member_added":
			return sentence(
				"Added",
				email ?? "a member",
				"to a project",
				role && `as ${role}`
			)
		case "project.member_changed":
			return sentence(
				"Changed role of",
				email ?? "a member",
				"in a project",
				previousRole && `from ${previousRole}`,
				role && `to ${role}`
			)
		case "project.member_removed":
			return sentence("Removed", email ?? "a member", "from a project")
		case "api_key.created":
			return sentence("Created API key", keyPrefix)
		case "api_key.revoked":
			return sentence("Revoked API key", keyPrefix)
		case "dashboard.created":
			return sentence("Created dashboard", name)
		case "dashboard.updated":
			return sentence("Updated dashboard", name)
		case "dashboard.deleted":
			return sentence("Deleted dashboard", name)
		default:
			return humanize(event.action ?? "Unknown action")
	}
}
