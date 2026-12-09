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
	"retentionDays",
	"role",
] as const
const userFields = ["id", "email", "displayName", "role"] as const

export type Org = WithRequired<
	Schemas["OrgResponse"],
	(typeof orgFields)[number]
>
export type Project = WithRequired<
	Schemas["ProjectResponse"],
	(typeof projectFields)[number]
>
export type CurrentUser = WithRequired<
	Schemas["UserResponse"],
	(typeof userFields)[number]
>

/** Where the instance metrics dashboard lives; its definition arrives with the location. */
export type MetricsLocation = {
	projectId: string
	projectSlug: string
	definition: unknown
}

/** Whether the user administers the whole instance, not just an organisation. */
export function isInstanceAdmin(user: Pick<CurrentUser, "role"> | null) {
	return user?.role === "ADMIN"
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

export function toCurrentUser(response: Schemas["UserResponse"]): CurrentUser {
	return requireFields(response, userFields)
}
