import { describe, expect, test } from "bun:test"
import type { DataPanel } from "../dashboards"
import { panelQuery } from "./analytics"

const panel: DataPanel = {
	id: "stat-1",
	title: "Visits",
	type: "stat",
	grid: { x: 0, y: 0, w: 6, h: 4 },
	query: { aggregation: "count", interval: "auto" },
}

const input = {
	projectId: "project",
	dashboardId: "dashboard",
	panel,
	variableValues: {},
	timeRange: { from: "now-7d", to: "now" },
	refetchIntervalMs: 10_000 as number | false,
}

describe("panelQuery key", () => {
	test("ignores refresh, queueing and visibility, so they never split the cache", () => {
		const plain = panelQuery({ ...input, previous: false })
		const queued = panelQuery({
			...input,
			previous: false,
			refetchIntervalMs: false,
			queueing: { isVisible: () => false },
		})
		expect(queued.queryKey).toEqual(plain.queryKey)
	})

	test("is the same for equal inputs and differs per period and range", () => {
		const current = panelQuery({ ...input, previous: false })
		expect(panelQuery({ ...input, previous: false }).queryKey).toEqual(
			current.queryKey
		)
		expect(panelQuery({ ...input, previous: true }).queryKey).not.toEqual(
			current.queryKey
		)
		expect(
			panelQuery({
				...input,
				timeRange: { from: "now-24h", to: "now" },
				previous: false,
			}).queryKey
		).not.toEqual(current.queryKey)
	})
})

describe("panelQuery refresh", () => {
	test("does not poll when there is no interval", () => {
		expect(
			panelQuery({ ...input, refetchIntervalMs: false, previous: false })
				.refetchInterval
		).toBe(false)
	})

	test("staggers the interval per panel", () => {
		const first = panelQuery({ ...input, previous: false })
		const other = panelQuery({
			...input,
			panel: { ...panel, id: "stat-2" },
			previous: false,
		})
		expect(first.refetchInterval).toBeGreaterThanOrEqual(10_000)
		expect(first.refetchInterval).not.toBe(other.refetchInterval)
	})

	test("the previous period of a fixed range never refetches on its own", () => {
		const fixed = {
			...input,
			timeRange: { from: "2026-01-01T00:00:00Z", to: "2026-01-08T00:00:00Z" },
		}
		expect(panelQuery({ ...fixed, previous: true }).refetchInterval).toBe(false)
		expect(panelQuery({ ...fixed, previous: false }).refetchInterval).not.toBe(
			false
		)
		expect(panelQuery({ ...input, previous: true }).refetchInterval).not.toBe(
			false
		)
	})
})
