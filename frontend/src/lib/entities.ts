import type { components } from "@/api/schema"

type Schemas = components["schemas"]

type WithRequired<TValue, TKey extends keyof TValue> = TValue & {
	[P in TKey]-?: NonNullable<TValue[P]>
}

/**
 * The generated types mark every response field optional. This is the one place
 * that checks the fields the app relies on, so everything downstream gets plain
 * required types instead of `??` defaults and `!` assertions.
 *
 * @throws Error when a required field is missing from the response
 */
function requireFields<TValue extends object, TKey extends keyof TValue>(
	value: TValue,
	keys: readonly TKey[]
): WithRequired<TValue, TKey> {
	if (!hasFields(value, keys)) {
		const missing = keys.find((key) => value[key] == null)
		throw new Error(`The server response is missing "${String(missing)}".`)
	}
	return value
}

function hasFields<TValue extends object, TKey extends keyof TValue>(
	value: TValue,
	keys: readonly TKey[]
): value is WithRequired<TValue, TKey> {
	return keys.every((key) => value[key] != null)
}

const orgFields = ["id", "slug", "name", "role"] as const
const projectFields = [
	"id",
	"orgId",
	"slug",
	"name",
	"type",
	"retentionDays",
	"role",
] as const
const projectTypeFields = ["type", "label"] as const
const projectPackFields = [
	"type",
	"label",
	"pages",
	"presets",
	"events",
	"metrics",
] as const
const userFields = ["id", "email", "displayName", "role"] as const

type Org = WithRequired<Schemas["OrgResponse"], (typeof orgFields)[number]>
export type Project = WithRequired<
	Schemas["ProjectResponse"],
	(typeof projectFields)[number]
>
export type ProjectType = WithRequired<
	Schemas["ProjectTypeResponse"],
	(typeof projectTypeFields)[number]
>
export type ProjectPack = WithRequired<
	Schemas["ProjectPackResponse"],
	(typeof projectPackFields)[number]
>
type CurrentUser = WithRequired<
	Schemas["UserResponse"],
	(typeof userFields)[number]
>

/** Where the instance metrics dashboard lives; its definition arrives with the location. */
type MetricsLocation = {
	projectId: string
	projectSlug: string
	definition: unknown
}

/** Whether the user administers the whole instance, not just an organisation. */
export function isInstanceAdmin(user: Pick<CurrentUser, "role"> | null) {
	return user?.role === "ADMIN"
}

export function orgIsOwner(org: Pick<Org, "role">) {
	return org.role === "OWNER"
}

/** Owners and admins can change organisation settings; members only read them. */
export function orgCanEdit(org: Pick<Org, "role">) {
	return orgIsOwner(org) || org.role === "ADMIN"
}

export function projectIsAdmin(project: Pick<Project, "role">) {
	return project.role === "ADMIN"
}

/** Editors and admins can change dashboards; viewers see them read-only. */
export function projectCanEditDashboards(project: Pick<Project, "role">) {
	return project.role === "EDITOR" || project.role === "ADMIN"
}

export function toMetricsLocation(
	response: Schemas["MetricsLocationResponse"]
): MetricsLocation {
	return requireFields(response, [
		"projectId",
		"projectSlug",
		"definition",
	] as const)
}

export function toOrg(response: Schemas["OrgResponse"]): Org {
	return requireFields(response, orgFields)
}

export function toProject(response: Schemas["ProjectResponse"]): Project {
	return requireFields(response, projectFields)
}

export function toProjectType(
	response: Schemas["ProjectTypeResponse"]
): ProjectType {
	return requireFields(response, projectTypeFields)
}

export function toProjectPack(
	response: Schemas["ProjectPackResponse"]
): ProjectPack {
	return requireFields(response, projectPackFields)
}

export function toCurrentUser(response: Schemas["UserResponse"]): CurrentUser {
	return requireFields(response, userFields)
}
