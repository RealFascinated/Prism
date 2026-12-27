import { gamePlaceholder } from "@/lib/queries/games/game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import { formatValue } from "@/lib/format/formats"
import type { TimeRange } from "@/lib/format/time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "@/lib/queries/games/game-analytics"
import { queryKeys } from "@/lib/queries/keys"
import { resolveAt } from "@/lib/queries/servers/server-analytics"
import { ratioOf } from "@/lib/games/game-values"
import { numberOrNull } from "@/lib/format/numbers"
import { playerKind } from "@/lib/queries/players/players"

/** The first-touch dimension that names a domain. Only network.join carries it. */
const domainDimension = "join_host"

/** The actor partition the server filter narrows on. */
const serverPartition = "server"

/** The retention horizon the page reads, in days. */
const domainHorizonDays = 7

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

/** The series key of the new players per entry date: `cohort_size` at the page horizon. */
const newPlayersMetric = "new_players"

/** The series key of the day 7 returns per entry date: `retained_actors` at the page horizon. */
const returnedMetric = "returned"

/**
 * Builds the domain request over a range for the given metrics, one daily series per metric and domain.
 *
 * @param scope the range and the server filter
 * @param metrics the metrics to read, each keyed by the series it produces
 */
function domainRequest(
	scope: DomainScope,
	metrics: NonNullable<GameAnalyticsRequest["metrics"]>
): GameAnalyticsRequest {
	return {
		source: "actors",
		actor_kind: playerKind,
		horizon_days: [domainHorizonDays],
		acquisition_dimension: domainDimension,
		metrics,
		interval: "1d",
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...serverFilter(scope.serverId),
	}
}

/**
 * The request for new players per entry date, one series per domain. `cohort_size` at horizon 7 is
 * the count of players whose first retained day falls on that date, which is the first-entry count.
 *
 * @param scope the range and the server filter
 */
export function domainTrendRequest(scope: DomainScope): GameAnalyticsRequest {
	return domainRequest(scope, [
		{ key: newPlayersMetric, aggregation: "cohort_size" },
	])
}

/**
 * The request behind the page's trend and whole-range table: the new players and day 7 returns per
 * entry date and domain. The table is derived from these days, so both read the same answer.
 *
 * @param scope the range and the server filter
 */
function domainRangeRequest(scope: DomainScope): GameAnalyticsRequest {
	return domainRequest(scope, [
		{ key: newPlayersMetric, aggregation: "cohort_size" },
		{ key: returnedMetric, aggregation: "retained_actors" },
	])
}

/**
 * The new players per entry date for a range, resolved when it runs so a refresh reads the newest
 * data. The previous period of the comparison only needs this trend.
 *
 * @param projectId the project from the route
 * @param range the previous period for the comparison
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
 * The page's domain query for a range: its trend and whole-range table come from this one answer.
 *
 * @param projectId the project from the route
 * @param range the page range
 * @param serverId the server the page is scoped to, if any
 */
export function domainRangeQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined
) {
	return domainQuery(projectId, "range", range, serverId)
}

/**
 * Builds one domain query. The shape and range are part of the key; the instants are read when the
 * query runs.
 *
 * @param projectId the project from the route
 * @param shape the trend-only request or the page's range request
 * @param range the range to read
 * @param serverId the server the page is scoped to, if any
 */
function domainQuery(
	projectId: string,
	shape: "trend" | "range",
	range: TimeRange,
	serverId: string | undefined
) {
	return queryOptions({
		...gamePlaceholder(projectId, shape, serverId),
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
					: domainRangeRequest(scope)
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
	return [...domainValuesOf(response, newPlayersMetric)].map(
		([label, values]) => ({ label, kind: domainRowKindOf(label), values })
	)
}

/**
 * The per-day values of one metric for each domain at the page horizon. The `all` group is left out.
 *
 * @param response a domain answer
 * @param metric the series key of the metric to read
 */
function domainValuesOf(
	response: GameAnalyticsResponse,
	metric: string
): Map<string, (number | null)[]> {
	const valuesByLabel = new Map<string, (number | null)[]>()
	for (const series of response.series ?? []) {
		const label = series.group[domainDimension]
		if (
			series.metric !== metric ||
			label === allGroupLabel ||
			series.group.horizon !== String(domainHorizonDays)
		) {
			continue
		}
		valuesByLabel.set(label, series.values.map(numberOrNull))
	}
	return valuesByLabel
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
 * The whole-range figures of one domain from its per-day values. A day is observed when its new
 * players are known and settled when its returns are known. Eligible and returned only count settled
 * days, so an unsettled day cannot drag the rate down; eligible is null when no day has settled.
 *
 * @param newPlayers the new players of each entry date, null where the date is not observed
 * @param returned the day 7 returns of each entry date, null while the date is unsettled
 */
function wholeRangeOf(
	newPlayers: readonly (number | null)[],
	returned: readonly (number | null)[]
): Pick<DomainRow, "eligible" | "returned" | "immature"> {
	let settledDays = 0
	let settledEntrants = 0
	let settledReturned = 0
	let immature = 0
	for (const [day, count] of newPlayers.entries()) {
		if (count === null) {
			continue
		}
		// A day past the end of the returned series has not settled, like a null day.
		const dayReturned = returned.at(day) ?? null
		if (dayReturned === null) {
			immature += 1
		} else {
			settledDays += 1
			settledEntrants += count
			settledReturned += dayReturned
		}
	}
	return {
		eligible: settledDays > 0 ? settledEntrants : null,
		returned: settledEntrants > 0 ? settledReturned : null,
		immature,
	}
}

/**
 * The table rows of a domain answer, one per domain, the network's unattributed and other groups
 * included. The `all` group is left out.
 *
 * @param response the range answer carrying the new players and day 7 returns per entry date
 * @param newPlayers the new players of each label, from the trend lines
 */
export function domainRowsOf(
	response: GameAnalyticsResponse,
	newPlayers: ReadonlyMap<string, number | null>
): DomainRow[] {
	const returnedByLabel = domainValuesOf(response, returnedMetric)
	const rowsByLabel = new Map<string, DomainRow>()
	for (const [label, newPlayerDays] of domainValuesOf(
		response,
		newPlayersMetric
	)) {
		const kind = domainRowKindOf(label)
		// Entrants with no join domain are one row, whether the entry state was missing or held no host.
		const rowLabel = kind === "unknown" ? unattributedRowLabel : label
		const whole = wholeRangeOf(newPlayerDays, returnedByLabel.get(label) ?? [])
		const next: DomainRow = {
			label: rowLabel,
			kind: domainRowKindOf(rowLabel),
			newPlayers: newPlayers.get(label) ?? null,
			...whole,
			retention: null,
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
