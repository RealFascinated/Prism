import { describe, expect, test } from "bun:test"
import { dataPanel } from "../test-support"
import { panelQuery } from "./analytics"

const panel = dataPanel("stat-1", { x: 0, y: 0, w: 6, h: 4 })

const input = {
	projectId: "project",
	scopeKey: "dashboard",
	panel,
	variableValues: {},
	timeRange: { from: "now-7d", to: "now" },
	refetchIntervalMs: 10_000 as number | false,
}

describe("panelQuery key", () => {
	test("ignores refresh, queueing and visibility, so they never split the cache", () => {
		const plain = panelQuery(input)
		const queued = panelQuery({
			...input,
			refetchIntervalMs: false,
			queueing: { isVisible: () => false },
		})
		expect(queued.queryKey).toEqual(plain.queryKey)
	})
})

describe("panelQuery previous period", () => {
	const comparing = {
		...panel,
		display: { reduce: "sum" as const },
	}
	const keyOf = (candidate: typeof panel) =>
		JSON.stringify(panelQuery({ ...input, panel: candidate }).queryKey)

	test("a stat that shows a change asks for it in the same request", () => {
		expect(keyOf(comparing)).toContain('"previous_period":true')
	})

	test.each([
		["a stat showing the latest value", panel],
		[
			"a stat with groups",
			{ ...comparing, query: { ...comparing.query, group_by: ["region"] } },
		],
		[
			"a stat on the actors source",
			{
				...comparing,
				query: { ...comparing.query, source: "actors" as const },
			},
		],
	])("%s does not", (_name, candidate) => {
		expect(keyOf(candidate)).not.toContain("previous_period")
	})
})
