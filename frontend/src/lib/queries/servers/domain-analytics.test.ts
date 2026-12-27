import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import {
	domainRetentionText,
	domainRowKindOf,
	domainRowsOf,
	domainTrendLines,
	domainTrendRequest,
	newPlayersByLabel,
	sortDomainRows,
	type DomainRow,
} from "@/lib/queries/servers/domain-analytics"

const instants = {
	from: new Date(Date.UTC(2026, 11, 10)),
	to: new Date(Date.UTC(2026, 11, 17)),
}
const serverId = "01890a5d-ac96-774b-bcce-b302099a8057"

/** The per-day new players and day 7 returns of one domain, one entry per entry date. */
type DomainDays = {
	newPlayers: (number | null)[]
	returned: (number | null)[]
}

/** One whole-range derivation case: the per-day figures and the figures the row must show. */
type DerivationCase = {
	name: string
	days: DomainDays
	expected: Pick<DomainRow, "eligible" | "returned" | "immature" | "retention">
}

/**
 * A range answer with one `new_players` and one `returned` series per domain at horizon 7, the shape
 * the page's range request returns.
 *
 * @param domains the per-day figures of each domain label
 */
function rangeAnswer(
	domains: Record<string, DomainDays>
): GameAnalyticsResponse {
	const series = Object.entries(domains).flatMap(([label, days]) => [
		{
			metric: "new_players",
			group: { join_host: label, horizon: "7" },
			values: days.newPlayers,
		},
		{
			metric: "returned",
			group: { join_host: label, horizon: "7" },
			values: days.returned,
		},
	])
	return {
		from: "",
		to: "",
		elapsed_ms: 0,
		timestamps: [],
		series,
	} as GameAnalyticsResponse
}

describe("domainTrendRequest", () => {
	test("narrows the trend to the server's visits, and leaves it network-wide without one", () => {
		expect(domainTrendRequest({ instants, serverId }).filters).toEqual([
			{ property: "server", op: "eq", value: serverId },
		])
		expect(domainTrendRequest({ instants })).not.toHaveProperty("filters")
	})
})

describe("domain rows", () => {
	test("keeps the other and unattributed rows, folds unknown into unattributed and drops the all row", () => {
		const domains: Record<string, DomainDays> = {
			all: { newPlayers: [1000], returned: [500] },
			"host-0.example": { newPlayers: [10], returned: [5] },
			"host-1.example": { newPlayers: [10], returned: [5] },
			other: { newPlayers: [40], returned: [10] },
			unattributed: { newPlayers: [30], returned: [3] },
			unknown: { newPlayers: [5], returned: [1] },
		}

		const rows = domainRowsOf(rangeAnswer(domains), new Map())

		expect(rows).toHaveLength(4)
		expect(rows.find((row) => row.label === "host-0.example")?.kind).toBe(
			"domain"
		)
		expect(rows.find((row) => row.label === "other")?.kind).toBe("other")
		const unattributed = rows.find((row) => row.label === "unattributed")
		expect(unattributed?.kind).toBe("unattributed")
		expect(unattributed?.eligible).toBe(35)
		expect(unattributed?.returned).toBe(4)
		expect(rows.some((row) => row.label === "all")).toBe(false)
		expect(domainRowKindOf("unknown")).toBe("unknown")
	})

	test("an immature domain shows a dash, a settled zero return shows 0% and an unknown new-player count stays null", () => {
		const rows = domainRowsOf(
			rangeAnswer({
				"play.example": { newPlayers: [12], returned: [null] },
				"mc.example": { newPlayers: [20], returned: [5] },
				"zero.example": { newPlayers: [10], returned: [0] },
			}),
			new Map([["play.example", 12]])
		)

		const pending = rows.find(
			(row) => row.label === "play.example"
		) as DomainRow
		expect(pending.retention).toBeNull()
		expect(domainRetentionText(pending, "en")).toBe("–")
		expect(pending.newPlayers).toBe(12)
		const mature = rows.find((row) => row.label === "mc.example") as DomainRow
		expect(mature.retention).toBe(0.25)
		expect(mature.newPlayers).toBeNull()
		const zero = rows.find((row) => row.label === "zero.example") as DomainRow
		expect(domainRetentionText(zero, "en")).toBe("0.0%")
	})

	test.each<DerivationCase>([
		{
			name: "all immature days leave the eligible count and the return unknown",
			days: { newPlayers: [10, 4], returned: [null, null] },
			expected: {
				eligible: null,
				returned: null,
				immature: 2,
				retention: null,
			},
		},
		{
			name: "zero entrants give zero eligible and no return fraction",
			days: { newPlayers: [0, 0], returned: [0, 0] },
			expected: { eligible: 0, returned: null, immature: 0, retention: null },
		},
	])("$name", ({ days, expected }) => {
		const [row] = domainRowsOf(rangeAnswer({ "play.example": days }), new Map())

		expect({
			eligible: row.eligible,
			returned: row.returned,
			immature: row.immature,
			retention: row.retention,
		}).toEqual(expected)
	})

	test("regression: unsettled days stay out of the eligible count and the return rate", () => {
		// Settled days: 10 entrants, 3 returned and 6 entrants, 2 returned. Day 2 is unsettled with 4 entrants.
		const [row] = domainRowsOf(
			rangeAnswer({
				"play.example": { newPlayers: [10, 4, 6], returned: [3, null, 2] },
			}),
			new Map()
		)

		expect(row.eligible).toBe(16)
		expect(row.returned).toBe(5)
		expect(row.immature).toBe(1)
		expect(row.retention).toBeCloseTo(5 / 16, 10)
	})
})

describe("trend lines", () => {
	const trend = {
		from: "",
		to: "",
		elapsed_ms: 0,
		timestamps: [1, 2],
		series: [
			{
				metric: "new_players",
				group: { horizon: "7", join_host: "all" },
				values: [4, 6],
			},
			{
				metric: "new_players",
				group: { horizon: "7", join_host: "play.example" },
				values: [3, null],
			},
			{
				metric: "new_players",
				group: { horizon: "7", join_host: "unattributed" },
				values: [null, null],
			},
			{
				metric: "new_players",
				group: { horizon: "30", join_host: "play.example" },
				values: [9, 9],
			},
			{
				metric: "returned",
				group: { horizon: "7", join_host: "play.example" },
				values: [1, 1],
			},
		],
	} as GameAnalyticsResponse

	test("skips the all group, other horizons and other metrics", () => {
		const lines = domainTrendLines(trend)
		expect(lines.map((line) => line.label)).toEqual([
			"play.example",
			"unattributed",
		])
	})

	test("sums known days and leaves a domain with no known day null", () => {
		const totals = newPlayersByLabel(domainTrendLines(trend))
		expect(totals.get("play.example")).toBe(3)
		expect(totals.get("unattributed")).toBeNull()
	})
})

describe("sortDomainRows", () => {
	const rows: DomainRow[] = [
		{
			label: "b.example",
			kind: "domain",
			newPlayers: 5,
			eligible: 4,
			returned: 1,
			retention: 0.25,
			immature: 0,
		},
		{
			label: "a.example",
			kind: "domain",
			newPlayers: null,
			eligible: 2,
			returned: 2,
			retention: 1,
			immature: 0,
		},
		{
			label: "c.example",
			kind: "domain",
			newPlayers: 9,
			eligible: null,
			returned: null,
			retention: null,
			immature: 2,
		},
	]
	const labelOf = (row: DomainRow) => row.label

	test("puts unknown figures last in both directions", () => {
		expect(
			sortDomainRows(rows, labelOf, "newPlayers", "desc").map(
				(row) => row.label
			)
		).toEqual(["c.example", "b.example", "a.example"])
		expect(
			sortDomainRows(rows, labelOf, "newPlayers", "asc").map((row) => row.label)
		).toEqual(["b.example", "c.example", "a.example"])
	})

	test("sorts names alphabetically", () => {
		expect(
			sortDomainRows(rows, labelOf, "name", "asc").map((row) => row.label)
		).toEqual(["a.example", "b.example", "c.example"])
	})
})
