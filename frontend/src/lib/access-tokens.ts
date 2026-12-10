import type { components } from "@/api/schema"

type Schemas = components["schemas"]

export type AccessTokenScope = NonNullable<
	Schemas["AccessTokenResponse"]["scopes"]
>[number]

export const expiryOptions = [
	{ value: "30", label: "30 days", days: 30 },
	{ value: "90", label: "90 days", days: 90 },
	{ value: "365", label: "1 year", days: 365 },
	{ value: "never", label: "Never", days: undefined },
] as const

export type ExpiryValue = (typeof expiryOptions)[number]["value"]

/** The days to send for an expiry choice; undefined means the token never expires. */
export function expiryDays(value: ExpiryValue): number | undefined {
	return expiryOptions.find((option) => option.value === value)?.days
}

/** Write includes read, so a write token lists both and a read-only token lists one. */
export function selectedScopes(
	read: boolean,
	write: boolean
): AccessTokenScope[] {
	if (write) {
		return ["dashboards:read", "dashboards:write"]
	}
	return read ? ["dashboards:read"] : []
}

export function scopeLabel(scope: AccessTokenScope): string {
	return scope === "dashboards:write" ? "Dashboards: write" : "Dashboards: read"
}

/** The scopes to show for a token: write already covers read, so read is hidden next to it. */
export function displayScopes(scopes: AccessTokenScope[]): AccessTokenScope[] {
	return scopes.includes("dashboards:write") ? ["dashboards:write"] : scopes
}

/** The command that connects Claude Code to this site's MCP endpoint. */
export function mcpAddCommand(origin: string, token: string): string {
	return `claude mcp add --transport http prism ${origin}/api/mcp --header "Authorization: Bearer ${token}"`
}
