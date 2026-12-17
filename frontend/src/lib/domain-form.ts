import type {
	MinecraftDomain,
	MinecraftDomainRequest,
	MinecraftDomainUpdateRequest,
} from "./queries/domains"
import type { DomainRow } from "./queries/domain-analytics"

/** A join domain with the ID and revision the backend needs to edit or remove it. */
export type ListedDomain = MinecraftDomain & {
	id: string
	host: string
	revision: number
}

/** What the domain form holds, before it is normalised for the request. */
export type DomainFormValues = {
	host: string
	displayName: string
	notes: string
}

const hostLabel = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
const hostPattern = new RegExp(`^${hostLabel}(?:\\.${hostLabel})*$`)
const maxHostLength = 253

/**
 * Lowercases a typed host and drops surrounding spaces and one trailing dot, so the list never holds
 * the same host twice in different spellings.
 *
 * @param host the host as typed
 */
export function normalizeDomainHost(host: string): string {
	return host.trim().toLowerCase().replace(/\.$/, "")
}

/**
 * Whether a normalised host has a hostname shape. This is a light check; the backend decides which
 * hosts may be listed.
 *
 * @param host the host after `normalizeDomainHost`
 */
export function isDomainHostValid(host: string): boolean {
	return host.length <= maxHostLength && hostPattern.test(host)
}

/**
 * Whether a domain carries the ID and revision that editing and removing it need.
 *
 * @param domain a domain as the backend lists it
 */
export function isListedDomain(
	domain: MinecraftDomain
): domain is ListedDomain {
	return (
		domain.id !== undefined &&
		domain.host !== undefined &&
		domain.revision !== undefined
	)
}

/**
 * The body that adds a domain.
 *
 * @param values the form's typed values
 */
export function buildDomainRequest(
	values: DomainFormValues
): MinecraftDomainRequest {
	return {
		host: normalizeDomainHost(values.host),
		display_name: values.displayName.trim(),
		notes: values.notes.trim(),
	}
}

/**
 * The body that changes a domain. It carries the revision the form was opened from, so a save over
 * a change someone else made is refused.
 *
 * @param values the form's typed values
 * @param expectedRevision the revision of the domain when the form opened
 */
export function buildDomainUpdateRequest(
	values: DomainFormValues,
	expectedRevision: number
): MinecraftDomainUpdateRequest {
	return { ...buildDomainRequest(values), expected_revision: expectedRevision }
}

/**
 * The domain rows of the table with every listed domain that has none: a domain listed but without
 * joins in the range still shows, with zero new players.
 *
 * @param rows the domain rows the range's answer holds
 * @param listedDomains the project's listed domains
 */
export function withListedDomains(
	rows: readonly DomainRow[],
	listedDomains: readonly ListedDomain[]
): DomainRow[] {
	const labelsWithRows = new Set(rows.map((row) => row.label))
	const idleRows = listedDomains
		.filter((domain) => !labelsWithRows.has(domain.host))
		.map((domain): DomainRow => ({
			label: domain.host,
			kind: "domain",
			newPlayers: 0,
			eligible: 0,
			returned: 0,
			retention: null,
			immature: 0,
		}))
	return [...rows, ...idleRows]
}
