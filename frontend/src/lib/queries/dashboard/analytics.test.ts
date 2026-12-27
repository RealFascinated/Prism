import { describe, expect, test } from "bun:test"
import { dataPanel } from "@/lib/test-support"
import { createTimeAnchor } from "@/lib/format/time-anchor"
import { panelQuery } from "@/lib/queries/dashboard/analytics"

const panel = dataPanel("stat-1", { x: 0, y: 0, w: 6, h: 4 })

const input = {
	projectId: "project",
	scopeKey: "dashboard",
	panel,
	variableValues: {},
	timeRange: { from: "now-7d", to: "now" },
}

describe("panelQuery key", () => {
	test("ignores the anchor and whether it is enabled, so they never split the cache", () => {
		const plain = panelQuery(input)
		const deferred = panelQuery({
			...input,
			anchor: createTimeAnchor(0),
			enabled: false,
		})
		expect(deferred.queryKey).toEqual(plain.queryKey)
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
