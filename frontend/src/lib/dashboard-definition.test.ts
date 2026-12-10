import { describe, expect, test } from "bun:test"
import { ApiError } from "./api-error"
import { parseDashboardDefinition } from "./dashboard-definition"
import { effectiveCollapsedRows } from "./dashboard-rows"
import { starterDefinition } from "./dashboards"

describe("parseDashboardDefinition", () => {
	test("accepts a valid definition and returns the same object again", () => {
		const raw = structuredClone(starterDefinition)
		const first = parseDashboardDefinition(raw)
		expect(first.panels).toHaveLength(1)
		expect(parseDashboardDefinition(raw)).toBe(first)
	})

	test("rejects a wrong schema version", () => {
		const raw = { ...structuredClone(starterDefinition), schema_version: 1 }
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})

	test("rejects missing required fields", () => {
		expect(() => parseDashboardDefinition(null)).toThrow(ApiError)
		expect(() =>
			parseDashboardDefinition({ schema_version: 3, panels: [] })
		).toThrow(ApiError)
		expect(() =>
			parseDashboardDefinition({
				schema_version: 3,
				time: { from: "now-1h", to: "now" },
			})
		).toThrow(ApiError)
	})

	test("rejects a panel without a grid", () => {
		const raw = structuredClone(starterDefinition) as unknown as {
			panels: Record<string, unknown>[]
		}
		delete raw.panels[0].grid
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})

	test("defaults a row without collapsed to expanded so a toggle collapses it", () => {
		const raw = {
			schema_version: starterDefinition.schema_version,
			time: { from: "now-24h", to: "now" },
			panels: [
				{
					id: "overview",
					type: "row",
					title: "Server",
					grid: { x: 0, y: 0, w: 24, h: 1 },
				},
				{
					id: "players_now",
					type: "stat",
					title: "Players online",
					grid: { x: 0, y: 1, w: 6, h: 4 },
					query: { event_name: "server_players_online", aggregation: "latest" },
				},
			],
		}
		const { panels } = parseDashboardDefinition(raw)
		expect(panels[0]).toMatchObject({ collapsed: false })
		expect(effectiveCollapsedRows(panels, new Set())).toEqual(new Set())
		expect(effectiveCollapsedRows(panels, new Set(["overview"]))).toEqual(
			new Set(["overview"])
		)
	})

	test("rejects a panel of an unknown type", () => {
		const raw = structuredClone(starterDefinition) as unknown as {
			panels: Record<string, unknown>[]
		}
		raw.panels[0].type = "gauge"
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})
})
