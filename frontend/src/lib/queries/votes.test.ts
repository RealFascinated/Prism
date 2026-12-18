import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "./game-analytics"
import type { MinecraftVoteSite } from "./vote-sites"
import {
	comparisonRowsOf,
	comparisonStateOf,
	latestMatureBaselineDay,
	voteCountBucketLabels,
	voteDailyRequest,
	voteDepthBucketsOf,
	voteDepthRequest,
	voteMetric,
	voteSitesRequest,
	voteSiteRowsOf,
	voteStreakBucketLabels,
	voteSummaryOf,
	voteSummaryRequest,
	voterComparisonRequest,
	type VoteComparison,
} from "./votes"

const range = {
	from: new Date("2026-12-10T00:00:00.000Z"),
	to: new Date("2026-12-17T00:00:00.000Z"),
}
const serverId = "019b1d12-7947-7aff-8112-3ae88fabc922"
const site = "top-servers"

function answer(
	partial: Partial<GameAnalyticsResponse> = {}
): GameAnalyticsResponse {
	return {
		from: "2026-12-10T00:00:00.000Z",
		to: "2026-12-17T00:00:00.000Z",
		elapsed_ms: 1,
		...partial,
	}
}

describe("vote requests", () => {
	test("the summary counts votes and distinct voters, narrowed by server_scope and site filter", () => {
		const request = voteSummaryRequest({
			instants: range,
			serverId,
			site,
		})

		expect(request.source).toBe("events")
		expect(request.event_name).toBe("player.vote")
		expect(request.actor_kind).toBe("player")
		expect(request.metrics).toEqual([
			{ key: "votes", aggregation: "count" },
			{ key: "voters", aggregation: "unique_actors" },
		])
		expect(request.server_scope).toBe(serverId)
		expect(request.filters).toEqual([
			{ property: "site", op: "eq", value: site },
		])
	})

	test("the daily series and site table keep the site grouping apart", () => {
		const daily = voteDailyRequest({ instants: range })
		const sites = voteSitesRequest({ instants: range })

		expect(daily.interval).toBe("1d")
		expect(daily).not.toHaveProperty("server_scope")
		expect(daily).not.toHaveProperty("filters")
		expect(sites.group_by).toEqual(["site"])
		expect(sites.interval).toBeUndefined()
	})

	test("the comparison splits active players by a vote that day, scoped to the server and optional site", () => {
		const request = voterComparisonRequest(
			{ instants: range, serverId, site },
			"2026-12-10"
		)

		expect(request.source).toBe("actors")
		expect(request.actor_kind).toBe("player")
		expect(request.server_scope).toBe(serverId)
		expect(request).not.toHaveProperty("filters")
		expect(request.segment_comparison).toEqual({
			baseline_day: "2026-12-10",
			baseline: { event_name: "player.join" },
			split: { event_name: "player.vote", property: "site", value: site },
		})
	})

	test("the comparison without a site keeps the whole-site vote split", () => {
		const request = voterComparisonRequest({ instants: range }, "2026-12-10")
		expect(request.segment_comparison?.split).toEqual({
			event_name: "player.vote",
		})
	})

	test("depth histograms count player.vote per actor, scoped only by server", () => {
		const request = voteDepthRequest(
			{ instants: range, serverId },
			"event_streak_days_buckets"
		)

		expect(request.source).toBe("actors")
		expect(request.server_scope).toBe(serverId)
		expect(request.distribution).toEqual({
			measure: "event_streak_days_buckets",
			event_name: "player.vote",
		})
		expect(request).not.toHaveProperty("filters")
	})
})

describe("latestMatureBaselineDay", () => {
	test("picks the day whose seventh outcome day has finished before today", () => {
		expect(latestMatureBaselineDay(new Date("2026-12-18T00:00:00.000Z"))).toBe(
			"2026-12-10"
		)
		expect(latestMatureBaselineDay(new Date("2026-12-19T00:01:00.000Z"))).toBe(
			"2026-12-11"
		)
	})
})

describe("voteSummaryOf", () => {
	test("reads votes, voters and the per-voter ratio from the answer", () => {
		const summary = voteSummaryOf(
			answer({
				columns: [
					{ key: voteMetric.votes, type: "metric" },
					{ key: voteMetric.voters, type: "metric" },
				],
				rows: [[120, 50]],
			})
		)
		expect(summary).toEqual({ votes: 120, voters: 50, votesPerVoter: 2.4 })
	})

	test("an empty or zero-voter answer leaves the ratio unknown, never zero", () => {
		const empty = voteSummaryOf(answer({ columns: [], rows: [] }))
		expect(empty).toEqual({
			votes: null,
			voters: null,
			votesPerVoter: null,
		})
		const noVoters = voteSummaryOf(
			answer({
				columns: [
					{ key: voteMetric.votes, type: "metric" },
					{ key: voteMetric.voters, type: "metric" },
				],
				rows: [[12, 0]],
			})
		)
		expect(noVoters.votesPerVoter).toBeNull()
	})
})

describe("comparisonRowsOf", () => {
	const full: VoteComparison = {
		status: "ok",
		baseline_day: "2026-12-10",
		outcome_day: "2026-12-17",
		minimum_sample: 20,
		groups: [
			{
				group: "matched",
				size: 124,
				returned: 44,
				return_rate: 0.3548,
				mean_connected_ms: 19_260_000,
				status: "ok",
			},
			{
				group: "unmatched",
				size: 626,
				returned: 142,
				return_rate: 0.2268,
				mean_connected_ms: 10_440_000,
				status: "ok",
			},
		],
	}

	test("shows the matched group as Voters and the unmatched group as Non-voters", () => {
		const rows = comparisonRowsOf(full)
		expect(rows.map((row) => row.label)).toEqual(["Voters", "Non-voters"])
		expect(rows[0]).toMatchObject({
			size: 124,
			returned: 44,
			returnRate: 0.3548,
			meanConnectedMs: 19_260_000,
			suppressed: false,
		})
	})

	test("a group under the sample floor shows no return percentage or playtime", () => {
		const suppressed: VoteComparison = {
			...full,
			groups: [
				{ ...full.groups[0] },
				{
					group: "unmatched",
					size: 19,
					returned: 9,
					return_rate: 0.4737,
					mean_connected_ms: 8_000_000,
					status: "suppressed",
				},
			],
		}
		const row = comparisonRowsOf(suppressed)[1]
		expect(row).toMatchObject({
			size: 19,
			returned: null,
			returnRate: null,
			meanConnectedMs: null,
			suppressed: true,
		})
	})
})

describe("comparisonStateOf", () => {
	test.each<
		[VoteComparison["status"], boolean, ReturnType<typeof comparisonStateOf>]
	>([
		["ok", false, "ready"],
		["ok", true, "empty"],
		["building", false, "processing"],
		["partial", false, "processing"],
		["immature", false, "immature"],
	])("status %s with empty %s is %s", (status, isEmpty, expected) => {
		const comparison: VoteComparison = {
			status,
			baseline_day: "2026-12-10",
			outcome_day: "2026-12-17",
			minimum_sample: 20,
			groups: isEmpty
				? []
				: [
						{
							group: "matched",
							size: 30,
							status: "ok",
							return_rate: 0.5,
						},
					],
		}
		expect(comparisonStateOf(comparison)).toBe(expected)
	})
})

describe("voteDepthBucketsOf", () => {
	test("the votes-per-voter buckets cover every voter and sum to the eligible count", () => {
		const buckets = voteDepthBucketsOf(
			{
				measure: "event_count_per_actor_buckets",
				status: "ok",
				edges: [1, 2, 3, 6, 11, 31],
				counts: [210, 96, 101, 41, 13, 1],
				eligible: 462,
			},
			voteCountBucketLabels
		)

		expect(buckets.map((bucket) => bucket.label)).toEqual([
			...voteCountBucketLabels,
		])
		expect(buckets.reduce((total, bucket) => total + bucket.actors, 0)).toBe(
			462
		)
		expect(buckets[0]?.share).toBeCloseTo(210 / 462)
	})

	test("a building answer has no buckets", () => {
		expect(
			voteDepthBucketsOf(
				{ measure: "event_streak_days_buckets", status: "building" },
				voteStreakBucketLabels
			)
		).toEqual([])
	})
})

describe("voteSiteRowsOf", () => {
	const sites: MinecraftVoteSite[] = [
		{
			id: "a",
			site: "top-servers",
			name: "Top servers",
			reporter_id: "r",
			enabled: true,
			revision: 1,
			updated_at: "2026-12-10T00:00:00Z",
		},
		{
			id: "b",
			site: "plain-site",
			name: "",
			enabled: true,
			revision: 1,
			updated_at: "2026-12-10T00:00:00Z",
		},
	]

	test("labels configured sites, keeps an old site's raw key and sorts by votes", () => {
		const rows = voteSiteRowsOf(
			answer({
				columns: [
					{ key: "site", type: "group" },
					{ key: voteMetric.votes, type: "metric" },
					{ key: voteMetric.voters, type: "metric" },
				],
				rows: [
					["plain-site", 10, 5],
					["old-site", 3, 2],
					["top-servers", 616, 280],
				],
			}),
			sites
		)

		expect(rows.map((row) => [row.label, row.votes, row.voters])).toEqual([
			["Top servers", 616, 280],
			["plain-site", 10, 5],
			["old-site", 3, 2],
		])
	})

	test("with no configured sites, rows keep their raw site key", () => {
		const rows = voteSiteRowsOf(
			answer({
				columns: [
					{ key: "site", type: "group" },
					{ key: voteMetric.votes, type: "metric" },
					{ key: voteMetric.voters, type: "metric" },
				],
				rows: [["top-servers", 12, 8]],
			}),
			[]
		)
		expect(rows[0]?.label).toBe("top-servers")
	})
})
