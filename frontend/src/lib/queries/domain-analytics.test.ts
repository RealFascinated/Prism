import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "./game-analytics"
import {
	domainRowKindOf,
	domainRowsOf,
	domainTableQuery,
	domainTableRequest,
	domainTrendLines,
	domainTrendQuery,
	domainTrendRequest,
	isDomainBuilding,
	newPlayersByLabel,
	retentionStatusOf,
	sortDomainRows,
	type DomainRow,
} from "./domain-analytics"

const instants = {
	from: new Date(Date.UTC(2026, 11, 10)),
	to: new Date(Date.UTC(2026, 11, 17)),
}
const serverId = "01890a5d-ac96-774b-bcce-b302099a8057"

const tableColumns = [
	{ key: "join_host", type: "group" as const },
	{ key: "horizon", type: "group" as const },
	{ key: "eligible", type: "metric" as const },
	{ key: "returned", type: "metric" as const },
	{ key: "retention", type: "metric" as const },
	{ key: "immature_cohorts", type: "metric" as const },
	{ key: "truncated_cohorts", type: "metric" as const },
]

/** A table answer row: the label, the horizon, then the metric figures in column order. */
function tableRow(
	label: string,
	eligible: number | null,
	returned: number | null,
	retention: number | null,
	immature = 0
) {
	return [label, "7", eligible, returned, retention, immature, 0]
}

function tableAnswer(rows: unknown[][]): GameAnalyticsResponse {
	return {
		from: "",
		to: "",
		elapsed_ms: 0,
		columns: tableColumns,
		rows,
	}
}

describe("domainTrendRequest", () => {
	test("reads the page range per day for join_host at horizon 7 without a stream", () => {
		const request = domainTrendRequest({ instants })
		expect(request).toMatchObject({
			source: "actors",
			actor_kind: "player",
			horizon_days: [7],
			acquisition_dimension: "join_host",
			interval: "1d",
			from: "2026-12-10T00:00:00.000Z",
			to: "2026-12-17T00:00:00.000Z",
		})
		expect(request.stream).toBeUndefined()
		expect(request.filters).toBeUndefined()
	})

	test("narrows to the server's visits with an equality filter on the partition", () => {
		expect(domainTrendRequest({ instants, serverId }).filters).toEqual([
			{ property: "server", op: "eq", value: serverId },
		])
	})
})

describe("domainTableRequest", () => {
	test("asks for a whole-range table with no interval and the server filter when scoped", () => {
		const request = domainTableRequest({ instants, serverId })
		expect(request.interval).toBeUndefined()
		expect(request.metrics?.map((metric) => metric.aggregation)).toEqual([
			"cohort_size",
			"retained_actors",
			"retention",
		])
		expect(request.filters).toEqual([
			{ property: "server", op: "eq", value: serverId },
		])
	})
})

describe("domain queries", () => {
	test("differ per project so one project's answer never serves another", () => {
		expect(
			domainTableQuery("project-a", { from: "now-30d", to: "now" }, undefined)
				.queryKey
		).not.toEqual(
			domainTableQuery("project-b", { from: "now-30d", to: "now" }, undefined)
				.queryKey
		)
	})

	test("differ per range and server", () => {
		const base = domainTrendQuery(
			"project-a",
			{ from: "now-30d", to: "now" },
			undefined
		).queryKey
		expect(
			domainTrendQuery("project-a", { from: "now-7d", to: "now" }, undefined)
				.queryKey
		).not.toEqual(base)
		expect(
			domainTrendQuery("project-a", { from: "now-30d", to: "now" }, serverId)
				.queryKey
		).not.toEqual(base)
	})
})

describe("domain rows", () => {
	test("keeps the unattributed and other rows beside a capped set of domains", () => {
		const domains = Array.from({ length: 50 }, (_, index) =>
			tableRow(`host-${index}.example`, 10, 5, 0.5)
		)
		const response = tableAnswer([
			tableRow("all", 1000, 500, 0.5),
			...domains,
			tableRow("other", 40, 10, 0.25),
			tableRow("unattributed", 30, 3, 0.1),
		])

		const rows = domainRowsOf(response, new Map())

		expect(rows).toHaveLength(52)
		expect(rows.find((row) => row.label === "unattributed")?.kind).toBe(
			"unattributed"
		)
		expect(rows.find((row) => row.label === "other")?.kind).toBe("other")
		expect(rows.some((row) => row.label === "all")).toBe(false)
	})

	test("a pending domain shows no retention while its cohorts are immature", () => {
		const rows = domainRowsOf(
			tableAnswer([
				tableRow("play.example", 0, 0, null, 3),
				tableRow("mc.example", 20, 5, 0.25),
			]),
			new Map([["play.example", 12]])
		)

		const pending = rows.find(
			(row) => row.label === "play.example"
		) as DomainRow
		expect(retentionStatusOf(pending)).toBe("pending")
		expect(pending.newPlayers).toBe(12)
		expect(
			retentionStatusOf(
				rows.find((row) => row.label === "mc.example") as DomainRow
			)
		).toBe("value")
	})

	test("an unknown new-player count stays null rather than zero", () => {
		const rows = domainRowsOf(
			tableAnswer([tableRow("mc.example", 20, 5, 0.25)]),
			new Map()
		)
		expect(rows[0].newPlayers).toBeNull()
	})

	test("a raw host with no registered domain is a domain row", () => {
		expect(domainRowKindOf("play.example.com")).toBe("domain")
		expect(domainRowKindOf("unknown")).toBe("unknown")
	})
})

describe("building state", () => {
	test("a building answer is flagged so the page shows no group counts", () => {
		expect(
			isDomainBuilding({
				from: "",
				to: "",
				elapsed_ms: 0,
				coverage: { status: "building", revision: 0, gaps: [] },
			})
		).toBe(true)
		expect(
			isDomainBuilding({
				from: "",
				to: "",
				elapsed_ms: 0,
				coverage: { status: "ready", revision: 1, gaps: [] },
			})
		).toBe(false)
	})
})

describe("trend lines", () => {
	const trend = {
		from: "",
		to: "",
		elapsed_ms: 0,
		timestamps: [1, 2],
		series: [
			{ group: { horizon: "7", join_host: "all" }, values: [4, 6] },
			{ group: { horizon: "7", join_host: "play.example" }, values: [3, null] },
			{
				group: { horizon: "7", join_host: "unattributed" },
				values: [null, null],
			},
			{ group: { horizon: "30", join_host: "play.example" }, values: [9, 9] },
		],
	} as GameAnalyticsResponse

	test("skips the all group and other horizons", () => {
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
