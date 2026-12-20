import { gamePlaceholder } from "./game-placeholder"
import { queryOptions } from "@tanstack/react-query"
import { z } from "zod"
import type { components } from "@/api/schema"
import type { TimeRange } from "../time-range"
import {
	fetchGameAnalytics,
	type GameAnalyticsRequest,
	type GameAnalyticsResponse,
} from "./game-analytics"
import { gamePageSearchSchema } from "./game-page"
import { queryKeys } from "./keys"
import { numberOrNull, playerKind, tableFigures } from "./players"
import { resolveAt } from "./server-analytics"
import type { MinecraftVoteSite } from "./vote-sites"

/** The search state of the Votes page, on top of the shared game page state. */
export const votesSearchSchema = gamePageSearchSchema.extend({
	site: z.string().min(1).max(64).optional().catch(undefined),
})

export type VotesSearch = z.infer<typeof votesSearchSchema>

/** The event a recorded vote is sent as. */
export const voteEvent = "player.vote"

/** The activity event a player is counted as active on for the voter comparison baseline. */
export const voteBaselineEvent = "player.join"

/** The site choice that leaves votes across every configured site; not a valid service name. */
export const allSites = "__all"

/** The metric keys the vote tables and series read their figures under. */
export const voteMetric = {
	votes: "votes",
	voters: "voters",
} as const

/** The bucket labels of the votes-per-voter histogram, in the backend's edge order. */
export const voteCountBucketLabels = [
	"1 vote",
	"2 votes",
	"3–5 votes",
	"6–10 votes",
	"11–30 votes",
	"31 or more",
] as const

/** The bucket labels of the voting-streak histogram, in the backend's edge order. */
export const voteStreakBucketLabels = [
	"1 day",
	"2–3 days",
	"4–7 days",
	"8–14 days",
	"15–30 days",
	"31 days or more",
] as const

/** The distribution measures that answer vote depth. */
export type VoteDepthMeasure =
	"event_count_per_actor_buckets" | "event_streak_days_buckets"

/** The page-level scope a vote request shares: the range, optional server and optional site. */
export type VoteScope = {
	instants: { from: Date; to: Date }
	serverId?: string
	site?: string
}

/** A scope that narrows only by server, for requests that take no other filter. */
type VoteServerScope = Pick<VoteScope, "instants" | "serverId">

function voteMetrics(): NonNullable<GameAnalyticsRequest["metrics"]> {
	return [
		{ key: voteMetric.votes, aggregation: "count" },
		{ key: voteMetric.voters, aggregation: "unique_actors" },
	]
}

function voteRequest(
	scope: VoteScope,
	extra: Partial<Pick<GameAnalyticsRequest, "interval" | "group_by">>
): GameAnalyticsRequest {
	return {
		source: "events",
		event_name: voteEvent,
		actor_kind: playerKind,
		metrics: voteMetrics(),
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...(scope.serverId === undefined ? {} : { server_scope: scope.serverId }),
		...(scope.site === undefined
			? {}
			: {
					filters: [{ property: "site", op: "eq", value: scope.site }],
				}),
		...extra,
	}
}

/**
 * The whole-range vote totals: every vote and the distinct voters who cast them.
 *
 * @param scope the range, server and site to read
 */
export function voteSummaryRequest(scope: VoteScope): GameAnalyticsRequest {
	return voteRequest(scope, {})
}

/**
 * The daily vote and voter series, one value per UTC day.
 *
 * @param scope the range, server and site to read
 */
export function voteDailyRequest(scope: VoteScope): GameAnalyticsRequest {
	return voteRequest(scope, { interval: "1d" })
}

/**
 * The votes and voters grouped by vote site over the whole range.
 *
 * @param scope the range, server and site to read
 */
export function voteSitesRequest(scope: VoteScope): GameAnalyticsRequest {
	return voteRequest(scope, { group_by: ["site"] })
}

/**
 * The voter and non-voter day 7 comparison of players active on the baseline day. The split is a
 * vote that day, narrowed to the chosen site when one is set.
 *
 * @param scope the range, server and site to read
 * @param baselineDay the UTC day to compare, written as YYYY-MM-DD
 */
export function voterComparisonRequest(
	scope: VoteScope,
	baselineDay: string
): GameAnalyticsRequest {
	return {
		source: "actors",
		actor_kind: playerKind,
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...(scope.serverId === undefined ? {} : { server_scope: scope.serverId }),
		segment_comparison: {
			baseline_day: baselineDay,
			baseline: { event_name: voteBaselineEvent },
			split:
				scope.site === undefined
					? { event_name: voteEvent }
					: { event_name: voteEvent, property: "site", value: scope.site },
		},
	}
}

/**
 * The per-actor vote count or voting streak histogram of the range.
 *
 * @param scope the range and server to read
 * @param measure the histogram measure to compute
 */
export function voteDepthRequest(
	scope: VoteServerScope,
	measure: VoteDepthMeasure
): GameAnalyticsRequest {
	return {
		source: "actors",
		actor_kind: playerKind,
		distribution: { measure, event_name: voteEvent },
		from: scope.instants.from.toISOString(),
		to: scope.instants.to.toISOString(),
		...(scope.serverId === undefined ? {} : { server_scope: scope.serverId }),
	}
}

/**
 * The latest UTC baseline day whose seventh outcome day is complete: seven days after it, plus the
 * outcome day itself, must lie before today.
 *
 * @param now the time the page reads at
 */
export function latestMatureBaselineDay(now: Date): string {
	const todayStart = Date.UTC(
		now.getUTCFullYear(),
		now.getUTCMonth(),
		now.getUTCDate()
	)
	return new Date(todayStart - 8 * 86_400_000).toISOString().slice(0, 10)
}

type VoteQueryShape =
	"summary" | "daily" | "sites" | "comparison" | "depth-count" | "depth-streak"

function voteQuery(
	projectId: string,
	shape: VoteQueryShape,
	range: TimeRange,
	serverId: string | undefined,
	site: string | undefined,
	build: (scope: VoteScope) => GameAnalyticsRequest
) {
	return queryOptions({
		...gamePlaceholder(projectId, shape, serverId, site),
		queryKey: queryKeys.gameAnalytics(projectId, {
			view: "votes",
			shape,
			range,
			server: serverId ?? null,
			site: site ?? null,
		}),
		queryFn: ({ signal }) => {
			const instants = resolveAt(range, new Date())
			return fetchGameAnalytics(
				projectId,
				build({ instants, serverId, site }),
				signal
			)
		},
	})
}

/** The whole-range vote totals query for the page's scope. */
export function voteSummaryQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined,
	site: string | undefined
) {
	return voteQuery(
		projectId,
		"summary",
		range,
		serverId,
		site,
		voteSummaryRequest
	)
}

/** The daily votes and voters query for the page's scope. */
export function voteDailyQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined,
	site: string | undefined
) {
	return voteQuery(projectId, "daily", range, serverId, site, voteDailyRequest)
}

/** The per-site votes and voters query for the page's scope. */
export function voteSiteRowsQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined,
	site: string | undefined
) {
	return voteQuery(projectId, "sites", range, serverId, site, voteSitesRequest)
}

/** The voter and non-voter day 7 comparison for the latest mature baseline day. */
export function voterComparisonQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined,
	site: string | undefined
) {
	return voteQuery(projectId, "comparison", range, serverId, site, (scope) =>
		voterComparisonRequest(scope, latestMatureBaselineDay(new Date()))
	)
}

/** One vote depth histogram over the page range and server. */
export function voteDepthQuery(
	projectId: string,
	range: TimeRange,
	serverId: string | undefined,
	measure: VoteDepthMeasure
) {
	const shape =
		measure === "event_count_per_actor_buckets" ? "depth-count" : "depth-streak"
	return voteQuery(projectId, shape, range, serverId, undefined, (scope) =>
		voteDepthRequest(
			{ instants: scope.instants, serverId: scope.serverId },
			measure
		)
	)
}

/** The headline vote figures of the range. Null figures are unknown, never zero. */
export type VoteSummary = {
	votes: number | null
	voters: number | null
	votesPerVoter: number | null
}

/**
 * The headline vote figures read from a whole-range table answer.
 *
 * @param response the summary answer
 */
export function voteSummaryOf(response: GameAnalyticsResponse): VoteSummary {
	const figures = tableFigures(response)
	const votes = figures.get(voteMetric.votes) ?? null
	const voters = figures.get(voteMetric.voters) ?? null
	return {
		votes,
		voters,
		votesPerVoter:
			votes !== null && voters !== null && voters > 0 ? votes / voters : null,
	}
}

/**
 * Whether the range has any reported votes.
 *
 * @param summary the range's headline figures
 */
export function hasVotes(summary: VoteSummary): boolean {
	return summary.votes !== null && summary.votes > 0
}

/**
 * One metric's daily values of a vote answer.
 *
 * @param response the daily answer
 * @param metric the metric key to read
 */
export function voteSeriesValues(
	response: GameAnalyticsResponse,
	metric: (typeof voteMetric)[keyof typeof voteMetric]
): (number | null)[] {
	const series = response.series?.find((line) => line.metric === metric)
	return series ? series.values.map(numberOrNull) : []
}

/**
 * The display label of a configured vote site: its name when it has one, else the site key.
 *
 * @param site the configured vote site
 */
export function voteSiteLabel(site: MinecraftVoteSite): string {
	const name = site.name.trim()
	return name === "" ? site.site : name
}

/** One row of the top sites table. */
export type VoteSiteRow = {
	site: string
	label: string
	votes: number | null
	voters: number | null
}

/**
 * The per-site vote rows of a table answer, labelled from the configured sites and sorted by votes
 * with the largest first. A site that is no longer configured keeps its raw key as its label.
 *
 * @param response the grouped table answer
 * @param sites the configured vote sites
 */
export function voteSiteRowsOf(
	response: GameAnalyticsResponse,
	sites: readonly MinecraftVoteSite[]
): VoteSiteRow[] {
	const labels = new Map(
		sites.map((site) => [site.site, voteSiteLabel(site)] as const)
	)
	const columns = response.columns ?? []
	const siteIndex = columns.findIndex((column) => column.key === "site")
	const votesIndex = columns.findIndex(
		(column) => column.key === voteMetric.votes
	)
	const votersIndex = columns.findIndex(
		(column) => column.key === voteMetric.voters
	)
	const rows: VoteSiteRow[] = []
	for (const row of response.rows ?? []) {
		const site = siteIndex < 0 ? undefined : row[siteIndex]
		if (typeof site !== "string") {
			continue
		}
		rows.push({
			site,
			label: labels.get(site) ?? site,
			votes: votesIndex < 0 ? null : numberOrNull(row[votesIndex]),
			voters: votersIndex < 0 ? null : numberOrNull(row[votersIndex]),
		})
	}
	return rows.sort((first, second) => {
		if (first.votes === second.votes) {
			return first.label.localeCompare(second.label)
		}
		if (first.votes === null) {
			return 1
		}
		if (second.votes === null) {
			return -1
		}
		return second.votes - first.votes
	})
}

/** One row of the voter and non-voter comparison table. */
export type VoteComparisonRow = {
	key: "matched" | "unmatched"
	label: string
	size: number
	returned: number | null
	returnRate: number | null
	meanConnectedMs: number | null
	suppressed: boolean
}

export type VoteComparison = components["schemas"]["SegmentComparison"]

const comparisonLabels = {
	matched: "Voters",
	unmatched: "Non-voters",
} as const

const comparisonKeys = ["matched", "unmatched"] as const

/**
 * The voter and non-voter rows of a comparison answer, in display order. A group under the
 * sample floor keeps its size but shows no return or playtime.
 *
 * @param comparison the comparison answer
 */
export function comparisonRowsOf(
	comparison: VoteComparison
): VoteComparisonRow[] {
	return comparisonKeys.flatMap((key) => {
		const group = comparison.groups.find((candidate) => candidate.group === key)
		if (group === undefined) {
			return []
		}
		const suppressed =
			group.status === "suppressed" || group.size < comparison.minimum_sample
		return [
			{
				key,
				label: comparisonLabels[key],
				size: group.size,
				returned: suppressed ? null : (group.returned ?? null),
				returnRate: suppressed ? null : (group.return_rate ?? null),
				meanConnectedMs: suppressed ? null : (group.mean_connected_ms ?? null),
				suppressed,
			},
		]
	})
}

export type VoteComparisonState = "ready" | "processing" | "immature" | "empty"

/**
 * Where a comparison answer stands: ready, still building, outcome day unfinished, or empty.
 *
 * @param comparison the comparison answer
 */
export function comparisonStateOf(
	comparison: VoteComparison
): VoteComparisonState {
	if (comparison.status === "immature") {
		return "immature"
	}
	if (comparison.status !== "ok") {
		return "processing"
	}
	return comparison.groups.length === 0 ? "empty" : "ready"
}

/** One bucket of a vote depth histogram. */
export type VoteDepthBucket = {
	label: string
	actors: number
	share: number | null
}

/**
 * The buckets of a vote depth histogram, with each bucket's share of the actors that voted.
 *
 * @param distribution the distribution answer
 * @param labels the bucket labels in the backend's edge order
 */
export function voteDepthBucketsOf(
	distribution: NonNullable<GameAnalyticsResponse["distribution"]>,
	labels: readonly string[]
): VoteDepthBucket[] {
	if (distribution.status !== "ok" || distribution.counts === undefined) {
		return []
	}
	const counts = distribution.counts
	const total =
		distribution.eligible ?? counts.reduce((sum, count) => sum + count, 0)
	if (total <= 0) {
		return []
	}
	return labels.slice(0, counts.length).map((label, index) => ({
		label,
		actors: counts[index],
		share: counts[index] / total,
	}))
}
