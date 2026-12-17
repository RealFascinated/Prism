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
		const plain = panelQuery({ ...input, previous: false })
		const queued = panelQuery({
			...input,
			previous: false,
			refetchIntervalMs: false,
			queueing: { isVisible: () => false },
		})
		expect(queued.queryKey).toEqual(plain.queryKey)
	})
})

describe("panelQuery refresh", () => {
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
