import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { type TimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { queryKeys } from "./keys"
import { resolveAt } from "./server-analytics"

/** The actor kind a player is stored as. */
export const playerKind = "player"

/** The partition key of the player kind: the server a visit belongs to. */
const serverPartitionKey = "server"

/** The horizon of the retention card: how many players came back by day 7 after their first entry. */
export const retentionHorizonDays = 7

/** Bucket width of the daily series, in seconds. */
export const dailyBucketSeconds = 86_400

/**
 * The actor metrics the Players page reads. Each value is the wire name the query API takes, and
 * also the series key the answer uses.
 */
export const playerMetric = {
	dau: "dau",
	wau: "wau",
	mau: "mau",
	stickiness: "stickiness",
	newActors: "new_actors",
	returningActors: "returning_actors",
	sessions: "sessions",
	sessionsPerActor: "sessions_per_actor",
	avgSessionMs: "avg_session_ms",
	medianSessionMs: "median_session_ms",
	connectedMs: "connected_ms",
	activeMs: "active_ms",
	cohortSize: "cohort_size",
	retainedActors: "retained_actors",
	retention: "retention",
} as const

export type PlayerMetric = (typeof playerMetric)[keyof typeof playerMetric]

/**
 * The backend's group state of players whose first-touch value is missing, and of players the
 * group cap left out. These are real rows, labelled rather than dropped.
 */
export const unknownGroup = "unknown"
export const unattributedGroup = "unattributed"
export const otherGroup = "other"

/**
 * A query without its range: the page resolves the range when the query runs, so a refresh reads
 * the newest data.
 */
export type PlayerQueryTemplate = Omit<GameAnalyticsRequest, "from" | "to">

type QueryFilter = components["schemas"]["QueryFilter"]

/**
 * The player scope: the kind and, when the page is scoped to one server, the filter that keeps
 * only that server's players. Without a server the whole network counts, every stream included.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 */
export function playerScope(serverId: string | undefined): PlayerQueryTemplate {
	const filters: QueryFilter[] | undefined =
		serverId === undefined
			? undefined
			: [{ property: serverPartitionKey, op: "eq", value: serverId }]
	return {
		source: "actors",
		actor_kind: playerKind,
		...(filters === undefined ? {} : { filters }),
	}
}

/**
 * The metric list of a request: each actor metric is read under its own name.
 *
 * @param metrics the actor metrics, all of one family
 */
function metricsOf(
	metrics: readonly PlayerMetric[]
): GameAnalyticsRequest["metrics"] {
	return metrics.map((metric) => ({
		key: metric,
		aggregation: metric,
	}))
}

/**
 * A daily series of daily metrics (active, new, returning, stickiness), one value per UTC day.
 *
 * @param metrics the daily metrics to read
 * @param serverId the server the page is scoped to, if any
 */
export function dailyTemplate(
	metrics: readonly PlayerMetric[],
	serverId: string | undefined
): PlayerQueryTemplate {
	return {
		...playerScope(serverId),
		metrics: metricsOf(metrics),
		interval: "1d",
	}
}

/**
 * The whole-range session figures: one row, no interval.
 *
 * @param metrics the session metrics to read
 * @param serverId the server the page is scoped to, if any
 */
export function sessionTemplate(
	metrics: readonly PlayerMetric[],
	serverId: string | undefined
): PlayerQueryTemplate {
	return { ...playerScope(serverId), metrics: metricsOf(metrics) }
}

/**
 * The cohort table: players grouped by the day they first entered, read at the retention horizon.
 * With an acquisition dimension the table has one row per group (country, continent or platform).
 *
 * @param serverId the server the page is scoped to, if any
 * @param acquisitionDimension the first-touch dimension to group by, or undefined for one row
 */
export function cohortTemplate(
	serverId: string | undefined,
	acquisitionDimension?: string
): PlayerQueryTemplate {
	return {
		...playerScope(serverId),
		metrics: metricsOf([
			playerMetric.cohortSize,
			playerMetric.retainedActors,
			playerMetric.retention,
		]),
		horizon_days: [retentionHorizonDays],
		...(acquisitionDimension === undefined
			? {}
			: { acquisition_dimension: acquisitionDimension }),
	}
}

/**
 * The full request for a template over a range.
 *
 * @param template the request without its range
 * @param range the page range, relative or absolute
 * @param now the time relative ends count from
 */
export function withInstants(
	template: PlayerQueryTemplate,
	range: TimeRange,
	now: Date
): GameAnalyticsRequest {
	const instants = resolveAt(range, now)
	return {
		...template,
		from: instants.from.toISOString(),
		to: instants.to.toISOString(),
	}
}

/**
 * The query for a template over a range. The key holds the project, the template and the range
 * text, so a project switch, a new server filter or a new range never serves another's results.
 *
 * @param projectId the project from the route
 * @param template the request without its range
 * @param range the page range, or the previous period when comparing
 */
export function playerQuery(
	projectId: string,
	template: PlayerQueryTemplate,
	range: TimeRange
) {
	return queryOptions({
		queryKey: queryKeys.gameAnalytics(projectId, {
			view: "players",
			template,
			range,
		}),
		queryFn: ({ signal }) =>
			fetchGameAnalytics(
				projectId,
				withInstants(template, range, new Date()),
				signal
			),
	})
}

/**
 * A number from an answer, or null when the value is missing or not finite. Unknown values stay
 * unknown: they are never read as zero.
 *
 * @param value one cell or point of an answer
 */
export function numberOrNull(value: unknown): number | null {
	return typeof value === "number" && Number.isFinite(value) ? value : null
}

/**
 * The values of one metric's series, one per bucket, oldest first. Empty when the answer has no
 * series for the metric.
 *
 * @param response a series answer
 * @param metric the metric to read
 */
export function seriesValues(
	response: GameAnalyticsResponse,
	metric: PlayerMetric
): (number | null)[] {
	const series = response.series?.find((line) => line.metric === metric)
	return series ? series.values.map(numberOrNull) : []
}

/**
 * The figures of a whole-range table with one row: a map from column key to value. Missing rows
 * give null figures, not zeros.
 *
 * @param response a table answer without groups
 */
export function tableFigures(
	response: GameAnalyticsResponse
): Map<string, number | null> {
	const figures = new Map<string, number | null>()
	const row = response.rows?.[0] ?? []
	;(response.columns ?? []).forEach((column, index) => {
		figures.set(column.key, numberOrNull(row[index]))
	})
	return figures
}

/** One group of an acquisition table: an entrant group with its cohort figures. */
export type EntrantGroup = {
	/** The group as the answer names it: a value, or one of the group states above. */
	group: string
	cohortSize: number | null
	retention: number | null
	immatureCohorts: number | null
}

/**
 * The groups of an acquisition cohort table, one per row, in the order the answer gives them.
 *
 * @param response a cohort table answer grouped by an acquisition dimension
 * @param dimension the grouping dimension, which names the group column
 */
export function entrantGroups(
	response: GameAnalyticsResponse,
	dimension: string
): EntrantGroup[] {
	const columns = response.columns ?? []
	const indexOf = (key: string) =>
		columns.findIndex((column) => column.key === key)
	const groupIndex = indexOf(dimension)
	const cohortSizeIndex = indexOf(playerMetric.cohortSize)
	const retentionIndex = indexOf(playerMetric.retention)
	const immatureIndex = indexOf("immature_cohorts")
	return (response.rows ?? []).map((row) => ({
		group: String(row[groupIndex] ?? ""),
		cohortSize: numberOrNull(row[cohortSizeIndex]),
		retention: numberOrNull(row[retentionIndex]),
		immatureCohorts: numberOrNull(row[immatureIndex]),
	}))
}

/**
 * Whether every entrant lands in the unknown group. The entry reporter that records the value is
 * then missing, so the card names the plugin instead of showing an unknown row as the whole answer.
 *
 * @param groups the groups of an acquisition table
 */
export function isEntryUnobserved(groups: readonly EntrantGroup[]): boolean {
	return (
		groups.length > 0 && groups.every((group) => group.group === unknownGroup)
	)
}

/**
 * The label of a group row. Unknown and unattributed groups are real rows with their own names.
 *
 * @param group the group as the answer names it
 */
export function groupLabelOf(group: string): string {
	if (group === unknownGroup) {
		return "Unknown"
	}
	if (group === unattributedGroup) {
		return "Unattributed"
	}
	if (group === otherGroup) {
		return "Other"
	}
	return group
}

/** What a retention figure shows: a value, a pending figure for an immature cohort, or unknown. */
export type RetentionFigure =
	| { state: "value"; value: number }
	| { state: "pending" }
	| { state: "unknown" }

/**
 * The retention of one group. A cohort whose horizon has not passed is pending, and an empty or
 * unknown cohort is unknown; neither is shown as 0%.
 *
 * @param group the group's cohort figures
 */
export function retentionFigure(group: {
	cohortSize: number | null
	retention: number | null
	immatureCohorts: number | null
}): RetentionFigure {
	if (
		group.retention !== null &&
		group.cohortSize !== null &&
		group.cohortSize > 0
	) {
		return { state: "value", value: group.retention }
	}
	if (group.immatureCohorts !== null && group.immatureCohorts > 0) {
		return { state: "pending" }
	}
	return { state: "unknown" }
}

/**
 * Whether the answer's history is still being built, so its figures are not complete yet.
 *
 * @param response any answer of the page
 */
export function isBuilding(response: GameAnalyticsResponse): boolean {
	return response.coverage?.status === "building"
}

/**
 * The note a partial history adds to a section: the days before the retained history are not
 * counted.
 *
 * @param response any answer of the page
 */
export function partialHistoryNotice(
	response: GameAnalyticsResponse
): string | undefined {
	return response.coverage?.status === "partial"
		? "Days before the retained history are not counted."
		: undefined
}

/**
 * Whether the project enables the player kind. A kind the project does not enable has no data,
 * and its cards say so instead of loading.
 *
 * @param kinds the project's enabled actor kinds
 */
export function isPlayerKindEnabled(
	kinds: readonly { kind?: string }[]
): boolean {
	return kinds.some((kind) => kind.kind === playerKind)
}
