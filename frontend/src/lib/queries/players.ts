import { gamePlaceholder } from "./game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import type { components } from "@/api/schema"
import { type TimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"
import { resolveAt } from "./server-analytics"

/** The actor kind a player is stored as. */
export const playerKind = "player"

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

/**
 * The player scope: the kind and, when the page is scoped to one server, that server's players, the same
 * players the events source counts for it (proxied joins included). Without a server the whole network counts.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 */
export function playerScope(serverId: string | undefined): PlayerQueryTemplate {
	return {
		source: "actors",
		actor_kind: playerKind,
		...(serverId === undefined ? {} : { server_scope: serverId }),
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
 * text so each range refreshes independently.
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
		...gamePlaceholder(projectId, template),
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

/** The group column that says whether a row is a value, a missing value or the total. */
const acquisitionStateKey = "acquisition_state"

/** The acquisition state of the total row, which sums every resolved entrant. */
const totalGroupState = "all"

/**
 * The groups of an acquisition cohort table, one per row, in the order the answer gives them. The
 * total row is left out: it is the sum of the groups, not a group.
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
	const stateIndex = indexOf(acquisitionStateKey)
	return (response.rows ?? [])
		.filter((row) => stateIndex < 0 || row[stateIndex] !== totalGroupState)
		.map((row) => ({
			group: String(row[groupIndex] ?? ""),
			cohortSize: numberOrNull(row[cohortSizeIndex]),
			retention: numberOrNull(row[retentionIndex]),
			immatureCohorts: numberOrNull(row[immatureIndex]),
		}))
}

/** The groups that describe a missing value; they always sort after the named groups. */
export const missingGroups: ReadonlySet<string> = new Set([
	unknownGroup,
	unattributedGroup,
	otherGroup,
])

/**
 * The groups in display order: the largest cohort first, with missing values last.
 *
 * @param groups the groups of an acquisition answer
 */
export function orderedGroups(groups: readonly EntrantGroup[]): EntrantGroup[] {
	return [...groups].sort((first, second) => {
		const firstMissing = missingGroups.has(first.group) ? 1 : 0
		const secondMissing = missingGroups.has(second.group) ? 1 : 0
		if (firstMissing !== secondMissing) {
			return firstMissing - secondMissing
		}
		return (second.cohortSize ?? 0) - (first.cohortSize ?? 0)
	})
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

/** The session and activity measures of the distribution query, by their wire names. */
export const distributionMeasure = {
	firstSession: "first_session_ms_buckets",
	earlyDropoff: "early_dropoff",
	secondSessionGap: "second_session_gap_ms",
	playtime: "playtime_ms_buckets",
	activityGrid: "activity_grid",
} as const

export type DistributionMeasure =
	(typeof distributionMeasure)[keyof typeof distributionMeasure]

/** One answer of a distribution query. */
export type ActorDistribution = NonNullable<
	GameAnalyticsResponse["distribution"]
>

/** One weekday and UTC hour of the activity grid, as the answer gives it. */
export type ActivityGridCell = NonNullable<ActorDistribution["grid"]>[number]

/** The weekdays of the activity grid, Monday first, ISO numbered from 1. */
export const weekdayCount = 7

/** The UTC hours of the activity grid. */
export const hourCount = 24

/**
 * A distribution query of the page: the measure over the player scope. A distribution takes no
 * aggregation, metrics or interval, so the template carries only the scope and the measure.
 *
 * @param measure the distribution to compute
 * @param serverId the server the page is scoped to, if any
 */
export function distributionTemplate(
	measure: DistributionMeasure,
	serverId: string | undefined
): PlayerQueryTemplate {
	return { ...playerScope(serverId), distribution: { measure } }
}

/** The span of one bucket: its lower edge and its upper edge, or null for the open-ended last one. */
export type BucketRange = { lower: number; upper: number | null }

/**
 * The span of each bucket, from the ascending lower edges of an answer. The last bucket is open
 * above, so its upper edge is null.
 *
 * @param edges the lower edges in milliseconds, ascending
 */
export function bucketRanges(edges: readonly number[]): BucketRange[] {
	return edges.map((lower, index) => ({
		lower,
		upper: index + 1 < edges.length ? edges[index + 1] : null,
	}))
}

/**
 * Whether a distribution can show figures yet. A building or partial answer has no counts, and an
 * answer with nothing in it has no population to show.
 *
 * - `processing`: the kind's history is still being built or no day is settled yet.
 * - `empty`: the window has no actors for this measure.
 * - `ready`: there are actors to show.
 */
export type DistributionState = "processing" | "empty" | "ready"

/**
 * The state of a distribution answer.
 *
 * @param distribution the answer
 * @param population the actors the answer describes, or null when the answer gives none
 */
export function distributionStateOf(
	distribution: ActorDistribution,
	population: number | null
): DistributionState {
	if (distribution.status !== "ok") {
		return "processing"
	}
	return population === null || population === 0 ? "empty" : "ready"
}

/**
 * The actors in the grid's observed hours, summed over every cell. Zero means no hour of the week
 * was observed, so the grid has nothing to show.
 *
 * @param cells the activity grid cells of an answer
 */
export function observedGridHours(cells: readonly ActivityGridCell[]): number {
	return cells.reduce((total, cell) => total + cell.observed_hours, 0)
}

/** One cell of the weekday by hour matrix: its mean active actors, null when no hour was observed. */
export type ActivityMatrixCell = {
	weekday: number
	hour: number
	observedHours: number
	averageActors: number | null
}

/**
 * The activity grid as a weekday by hour matrix, Monday first and hour 0 first. A cell the answer
 * does not list is unobserved, so it reads as null, never as zero.
 *
 * @param cells the activity grid cells of an answer, in any order
 * @returns one row per weekday, each with one cell per UTC hour
 */
export function activityMatrix(
	cells: readonly ActivityGridCell[]
): ActivityMatrixCell[][] {
	const byCell = new Map(
		cells.map((cell) => [`${cell.weekday}|${cell.hour}`, cell])
	)
	return Array.from({ length: weekdayCount }, (_, weekdayIndex) =>
		Array.from({ length: hourCount }, (_hour, hour) => {
			const weekday = weekdayIndex + 1
			const cell = byCell.get(`${weekday}|${hour}`)
			return {
				weekday,
				hour,
				observedHours: cell?.observed_hours ?? 0,
				averageActors: numberOrNull(cell?.average_actors ?? null),
			}
		})
	)
}

/** The join event: each visit's entry, where the entry owner reports the client facts. */
export const joinEvent = "network.join"

/** The join property holding the protocol number of the client. Absent when unknown. */
export const clientVersionProperty = "version"

/** The join property holding the lowercase client brand. Absent when unknown. */
export const clientBrandProperty = "client_brand"

/** The heartbeat event that carries the sampled ping, and the numeric property it samples. */
export const pingEvent = "player.heartbeat"
export const pingProperty = "ping_ms"

/** The acquisition dimension the ping sample groups players by. */
export const pingDimension = "country"

/**
 * The fewest ping samples a group needs before its percentiles are shown. A thinner group reads
 * as too few to trust, not as a figure.
 */
export const pingSampleFloor = 20

/** The metric key the client tables read their distinct player counts under. */
const clientPlayersKey = "players"

/**
 * The events query that counts the distinct players of each value of a join property over the
 * range, narrowed to one server when the page is scoped to it.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 * @param property the join property to group by
 */
export function clientTemplate(
	serverId: string | undefined,
	property: string
): PlayerQueryTemplate {
	return {
		source: "events",
		event_name: joinEvent,
		metrics: [{ key: clientPlayersKey, aggregation: "unique_actors" }],
		group_by: [property],
		...(serverId === undefined ? {} : { server_scope: serverId }),
	}
}

/**
 * The ping sample of the player scope: the sampled ping per acquisition group, read as p50 and p95.
 *
 * @param serverId the server the page is scoped to, if any
 */
export function pingTemplate(
	serverId: string | undefined
): PlayerQueryTemplate {
	return {
		...playerScope(serverId),
		sample: {
			event_name: pingEvent,
			property: pingProperty,
			acquisition_dimension: pingDimension,
		},
	}
}

/** A protocol version the backend names: its protocol number and its release label. */
export type ProtocolVersion =
	components["schemas"]["MinecraftProtocolVersionResponse"]

/** The static protocol version list changes only with a server release, so it is kept for a day. */
const protocolVersionsStaleMs = 24 * 60 * 60 * 1000

/**
 * The protocol versions the backend knows, newest first. The list is the same for every project.
 */
export function protocolVersionsQuery() {
	return queryOptions({
		queryKey: queryKeys.minecraftProtocolVersions(),
		staleTime: protocolVersionsStaleMs,
		queryFn: async () =>
			requireData(await api.GET("/api/v1/minecraft/protocol-versions")),
	})
}

/** One row of a client table: a value the entry owner reported, or null for the Unknown bucket. */
export type ClientShareRow = {
	value: string | null
	players: number
	share: number
}

/**
 * The rows of a client table: distinct players per reported value, largest first, with the
 * Unknown bucket (no value reported) last. A share is of every counted player, so the shares sum
 * to one. A player who reported two values in range counts under both.
 *
 * @param response a join answer grouped by one client property
 * @param property the grouped property, which names the value column
 */
export function clientShareRows(
	response: GameAnalyticsResponse,
	property: string
): ClientShareRow[] {
	const columns = response.columns ?? []
	const valueIndex = columns.findIndex((column) => column.key === property)
	const playersIndex = columns.findIndex(
		(column) => column.key === clientPlayersKey
	)
	const playersByValue = new Map<string | null, number>()
	for (const row of response.rows ?? []) {
		const players = numberOrNull(row[playersIndex])
		if (players === null) {
			continue
		}
		const raw = row[valueIndex]
		const value =
			raw === null || raw === undefined || raw === "" ? null : String(raw)
		playersByValue.set(value, (playersByValue.get(value) ?? 0) + players)
	}
	const counted = [...playersByValue].map(([value, players]) => ({
		value,
		players,
	}))
	const total = counted.reduce((sum, row) => sum + row.players, 0)
	return counted
		.sort((first, second) => {
			if (first.value === null || second.value === null) {
				return Number(first.value === null) - Number(second.value === null)
			}
			return (
				second.players - first.players ||
				first.value.localeCompare(second.value, undefined, { numeric: true })
			)
		})
		.map((row) => ({
			value: row.value,
			players: row.players,
			share: total === 0 ? 0 : row.players / total,
		}))
}

/**
 * The label of a reported protocol number: its release name when the list has it, otherwise the
 * number itself. A number is never guessed to a release.
 *
 * @param value the reported protocol number, as the answer gives it
 * @param versions the protocol versions the backend knows
 */
export function protocolLabelOf(
	value: string,
	versions: readonly ProtocolVersion[]
): string {
	const protocol = Number(value)
	return (
		versions.find((version) => version.protocol === protocol)?.label ?? value
	)
}

/** The sample answer of a ping query, and one acquisition group of it. */
type ActorSample = components["schemas"]["ActorSample"]
type ActorSampleGroup = components["schemas"]["ActorSampleGroup"]

/** The state of a ping sample: still building, nothing to show, or groups to show. */
export type PingState = "processing" | "empty" | "ready"

/**
 * The state of a ping sample. A building answer, or a partial one with no groups yet, is still
 * processing; a complete answer with no groups has no ping to show.
 *
 * @param sample the sample answer
 */
export function pingStateOf(sample: ActorSample): PingState {
	if (sample.status === "building") {
		return "processing"
	}
	if (sample.groups.length === 0) {
		return sample.status === "partial" ? "processing" : "empty"
	}
	return "ready"
}

/** What a ping group shows: its median and 95th percentile, too few samples, or unknown. */
export type PingFigure =
	| { state: "value"; median: number; p95: number }
	| { state: "too_few" }
	| { state: "unknown" }

/**
 * The ping figures of one group. A group under the sample floor is too few; a group whose
 * percentiles the answer leaves out is unknown. Neither is shown as 0 ms.
 *
 * @param group one acquisition group of a sample answer
 */
export function pingFigureOf(group: ActorSampleGroup): PingFigure {
	const samples = numberOrNull(group.samples)
	const median = numberOrNull(group.p50)
	const p95 = numberOrNull(group.p95)
	if (samples === null) {
		return { state: "unknown" }
	}
	if (samples < pingSampleFloor) {
		return { state: "too_few" }
	}
	if (median === null || p95 === null) {
		return { state: "unknown" }
	}
	return { state: "value", median, p95 }
}

/** One row of the ping table: its group, its players, its samples and its figure. */
export type PingRow = {
	value: string | null
	actors: number
	samples: number
	figure: PingFigure
}

/**
 * The ping rows, largest group first, with the Unknown group (null value) last.
 *
 * @param groups the groups of a sample answer
 */
export function pingRowsOf(groups: readonly ActorSampleGroup[]): PingRow[] {
	return groups
		.map((group) => ({
			value: group.value ?? null,
			actors: group.actors,
			samples: group.samples,
			figure: pingFigureOf(group),
		}))
		.sort((first, second) => {
			if (first.value === null || second.value === null) {
				return Number(first.value === null) - Number(second.value === null)
			}
			return second.actors - first.actors
		})
}
