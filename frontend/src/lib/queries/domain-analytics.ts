import { queryOptions } from "@tanstack/react-query"
import { formatValue } from "../formats"
import type { TimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { queryKeys } from "./keys"
import { resolveAt } from "./server-analytics"

/** The first-touch dimension that names a domain. Only network.join carries it. */
export const domainDimension = "join_host"

/** The actor kind every domain figure counts. */
export const domainActorKind = "player"

/** The actor partition the server filter narrows on. */
const serverPartition = "server"

/** The retention horizon the page reads, in days. */
export const domainHorizonDays = 7

/** The group the query reports for every entrant; the page does not show it as a row. */
const allGroupLabel = "all"

/** The label of the one row every entrant without a join domain is counted in. */
const unattributedRowLabel = "unattributed"

/** Group labels the query reserves for entrants without a registered domain. */
export type DomainRowKind =
	"domain" | "unattributed" | "unknown" | "other" | "incomplete"

const reservedKinds: Record<string, DomainRowKind> = {
	unattributed: "unattributed",
	unknown: "unknown",
	other: "other",
	incomplete: "incomplete",
}

/**
 * The kind of a group label in the answer. A host that is literally named like a reserved label
 * reads as that reserved group; the answer does not carry the group state separately.
 *
 * @param label the group label the answer reports for the join_host column
 */
export function domainRowKindOf(label: string): DomainRowKind {
	return reservedKinds[label] ?? "domain"
}

/** The page-level scope every domain request shares: the range and the optional server filter. */
type DomainScope = {
	instants: { from: Date; to: Date }
	serverId?: string
}

/**
 * The server filter as a request filter. An absent server leaves the request network-wide.
 *
 * @param serverId the server the page is scoped to, if any
 */
function serverFilter(
	serverId: string | undefined
): Pick<GameAnalyticsRequest, "filters"> {
	if (serverId === undefined) {
		return {}
	}
	return {
		filters: [{ property: serverPartition, op: "eq", value: serverId }],
	}
}

/**
 * The request for new players per entry date, one series per domain. `cohort_size` at horizon 7 is
 * the count of players whose first retained day falls on that date, which is the first-entry count.
 *
 * @param scope the range and the server filter
 */
export function domainTrendRequest(scope: DomainScope): GameAnalyticsRequest {
	return {
		source: "actors",
		actor_kind: domainActorKind,
		horizon_days: [domainHorizonDays],
		acquisition_dimension: domainDimension,
		metrics: [{ key: "new_players", aggregation: "cohort_size" }],
		interval: "1d",
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...serverFilter(scope.serverId),
	}
}

/**
 * The whole-range table: per domain, the eligible players (cohorts whose day 7 has settled), those
 * who returned on day 7 and the fraction. Immature cohorts are counted apart, never in the fraction.
 *
 * @param scope the range and the server filter
 */
export function domainTableRequest(scope: DomainScope): GameAnalyticsRequest {
	return {
		source: "actors",
		actor_kind: domainActorKind,
		horizon_days: [domainHorizonDays],
		acquisition_dimension: domainDimension,
		metrics: [
			{ key: "eligible", aggregation: "cohort_size" },
			{ key: "returned", aggregation: "retained_actors" },
			{ key: "retention", aggregation: "retention" },
		],
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...serverFilter(scope.serverId),
	}
}

/**
 * The trend query for a range, resolved when it runs so a refresh reads the newest data. The key
 * holds the range and server, so a project, range or server change never serves another's answer.
 *
 * @param projectId the project from the route
 * @param range the page range, or the previous period for the comparison
 * @param serverId the server the page is scoped to, if any
 */
export function domainTrendQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined
) {
	return domainQuery(projectId, "trend", range, serverId)
}

/**
 * The whole-range table query for a range; see {@link domainTableRequest}.
 *
 * @param projectId the project from the route
 * @param range the page range
 * @param serverId the server the page is scoped to, if any
 */
export function domainTableQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined
) {
	return domainQuery(projectId, "table", range, serverId)
}

/**
 * Builds one domain query. The shape and range are part of the key; the instants are read when the
 * query runs.
 *
 * @param projectId the project from the route
 * @param shape the trend series or the whole-range table
 * @param range the range to read
 * @param serverId the server the page is scoped to, if any
 */
function domainQuery(
	projectId: string,
	shape: "trend" | "table",
	range: TimeRange,
	serverId: string | undefined
) {
	return queryOptions({
		queryKey: queryKeys.gameAnalytics(projectId, {
			view: "domains",
			shape,
			range,
			server: serverId ?? null,
		}),
		queryFn: ({ signal }) => {
			const scope = { instants: resolveAt(range, new Date()), serverId }
			const request =
				shape === "trend"
					? domainTrendRequest(scope)
					: domainTableRequest(scope)
			return fetchGameAnalytics(projectId, request, signal)
		},
	})
}

/** One domain's row in the whole-range table. Null figures are unknown, never zero. */
export type DomainRow = {
	/** The group label the answer reports: the raw host, or a reserved label. */
	label: string
	kind: DomainRowKind
	/** Players whose first entry fell in the range, across every entry date, settled or not. */
	newPlayers: number | null
	/** Players whose day 7 has settled: the mature denominator. */
	eligible: number | null
	/** Eligible players who returned on day 7. */
	returned: number | null
	/** Returned over eligible, null while nothing is settled. */
	retention: number | null
	/** Cohorts whose day 7 has not settled yet. */
	immature: number
}

/** One domain's new players per entry date, aligned to the trend's timestamps. */
export type DomainTrendLine = {
	label: string
	kind: DomainRowKind
	values: (number | null)[]
}

/**
 * Whether the answer is still building its history. A building answer has no group counts, so the
 * page shows its building state rather than an empty or partial table.
 *
 * @param response a domain answer
 */
export function isDomainBuilding(response: GameAnalyticsResponse): boolean {
	return response.coverage?.status === "building"
}

/**
 * The per-domain trend lines of a trend answer. The `all` group is left out: it is the network total,
 * which the table and summary read from the rows instead.
 *
 * @param response the trend answer
 */
export function domainTrendLines(
	response: GameAnalyticsResponse
): DomainTrendLine[] {
	const lines: DomainTrendLine[] = []
	for (const series of response.series ?? []) {
		const label = series.group[domainDimension]
		if (
			label === allGroupLabel ||
			series.group.horizon !== String(domainHorizonDays)
		) {
			continue
		}
		lines.push({
			label,
			kind: domainRowKindOf(label),
			values: series.values.map(finiteOrNull),
		})
	}
	return lines
}

/**
 * The new players of each domain over the whole trend range. A domain with no observed day is null,
 * so the table shows it as unknown rather than zero.
 *
 * @param lines the trend lines of the answer
 */
export function newPlayersByLabel(
	lines: readonly DomainTrendLine[]
): Map<string, number | null> {
	return new Map(lines.map((line) => [line.label, sumOrNull(line.values)]))
}

/**
 * The table rows of a whole-range answer, one per domain, the network's unattributed and other
 * groups included. The `all` group is left out.
 *
 * @param response the whole-range table answer
 * @param newPlayers the new players of each label, from the trend answer
 */
export function domainRowsOf(
	response: GameAnalyticsResponse,
	newPlayers: ReadonlyMap<string, number | null>
): DomainRow[] {
	const columns = response.columns ?? []
	const indexOf = (key: string) =>
		columns.findIndex((column) => column.key === key)
	const horizonIndex = indexOf("horizon")
	const eligibleIndex = indexOf("eligible")
	const returnedIndex = indexOf("returned")
	const immatureIndex = indexOf("immature_cohorts")
	const rowsByLabel = new Map<string, DomainRow>()
	for (const row of response.rows ?? []) {
		const label = row[0]
		if (typeof label !== "string" || label === allGroupLabel) {
			continue
		}
		if (row[horizonIndex] !== String(domainHorizonDays)) {
			continue
		}
		const kind = domainRowKindOf(label)
		// Entrants with no join domain are one row, whether the entry state was missing or held no host.
		const rowLabel = kind === "unknown" ? unattributedRowLabel : label
		const next: DomainRow = {
			label: rowLabel,
			kind: domainRowKindOf(rowLabel),
			newPlayers: newPlayers.get(label) ?? null,
			eligible: numberAt(row, eligibleIndex),
			returned: numberAt(row, returnedIndex),
			retention: null,
			immature: numberAt(row, immatureIndex) ?? 0,
		}
		const existing = rowsByLabel.get(rowLabel)
		rowsByLabel.set(
			rowLabel,
			existing === undefined ? next : mergeRows(existing, next)
		)
	}
	return [...rowsByLabel.values()].map((row) => ({
		...row,
		retention: ratioOf(row.returned, row.eligible),
	}))
}

/**
 * Adds two rows of the same group. A figure stays unknown only when both sides are unknown.
 *
 * @param first one row
 * @param second the row of the same group
 */
function mergeRows(first: DomainRow, second: DomainRow): DomainRow {
	return {
		label: first.label,
		kind: first.kind,
		newPlayers: sumOrNull([first.newPlayers, second.newPlayers]),
		eligible: sumOrNull([first.eligible, second.eligible]),
		returned: sumOrNull([first.returned, second.returned]),
		retention: null,
		immature: first.immature + second.immature,
	}
}

/**
 * A returned share over its eligible base, null when the base is unknown or empty.
 *
 * @param returned players who returned
 * @param eligible players whose day 7 has settled
 */
function ratioOf(
	returned: number | null,
	eligible: number | null
): number | null {
	return returned === null || eligible === null || eligible === 0
		? null
		: returned / eligible
}

/**
 * The day 7 return cell text: the percentage when the cohorts are settled, or a dash while they are
 * immature or nobody is eligible.
 *
 * @param row the domain's table row
 * @param locale the locale the percentage is formatted in
 */
export function domainRetentionText(
	row: Pick<DomainRow, "retention">,
	locale: string
): string {
	return row.retention === null
		? "–"
		: formatValue(row.retention, "percent_unit", 1, locale)
}

/** The columns of the sortable table. */
export type DomainSortKey = "name" | "newPlayers" | "retention"

/**
 * The rows in table order. A null figure sorts after every value in either direction, so unknown
 * rows never rise to the top.
 *
 * @param rows the table rows
 * @param labelOf the display name a row sorts by
 * @param key the column to sort by
 * @param direction ascending or descending
 */
export function sortDomainRows(
	rows: readonly DomainRow[],
	labelOf: (row: DomainRow) => string,
	key: DomainSortKey,
	direction: "asc" | "desc"
): DomainRow[] {
	const sign = direction === "asc" ? 1 : -1
	const valueOf = (row: DomainRow): number | string | null =>
		key === "name" ? labelOf(row) : row[key]
	return [...rows].sort((first, second) => {
		const firstValue = valueOf(first)
		const secondValue = valueOf(second)
		if (firstValue === null || secondValue === null) {
			return firstValue === null && secondValue === null
				? 0
				: firstValue === null
					? 1
					: -1
		}
		if (typeof firstValue === "string" || typeof secondValue === "string") {
			return sign * String(firstValue).localeCompare(String(secondValue))
		}
		return sign * (firstValue - secondValue)
	})
}

/**
 * A finite number, or null when the answer holds no usable value.
 *
 * @param value one answer entry
 */
function finiteOrNull(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null
}

/**
 * The number in one table cell, or null when the cell is not a number.
 *
 * @param row one answer row
 * @param index the column index, -1 when the answer has no such column
 */
function numberAt(row: readonly unknown[], index: number): number | null {
	return index < 0 ? null : finiteOrNull(row[index])
}

/**
 * The sum of the known points, or null when none is known.
 *
 * @param values one point per bucket
 */
function sumOrNull(values: readonly (number | null)[]): number | null {
	const known = values.filter((value): value is number => value !== null)
	return known.length === 0
		? null
		: known.reduce((total, value) => total + value, 0)
}
