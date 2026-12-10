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

	test("accepts a metrics panel", () => {
		const raw = structuredClone(starterDefinition)
		const panel = raw.panels[0]
		if (panel.type === "row") {
			throw new Error("the starter starts with a data panel")
		}
		panel.query = {
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1m",
		}
		expect(parseDashboardDefinition(raw).panels).toHaveLength(1)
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

	// The shape the backend stores for a minimal create_dashboard call: every schema default filled in.
	const storedShape = () => ({
		schema_version: starterDefinition.schema_version,
		time: { from: "now-24h", to: "now" },
		refresh: "off",
		shared_crosshair: false,
		panels: [
			{
				id: "overview",
				type: "row",
				title: "Server",
				collapsed: false,
				grid: { x: 0, y: 0, w: 24, h: 1 },
			},
			{
				id: "players_now",
				type: "stat",
				title: "Players online",
				grid: { x: 0, y: 1, w: 6, h: 4 },
				query: {
					event_name: "server_players_online",
					aggregation: "latest",
					source: "events",
				},
				display: { format: "number", reduce: "last" },
			},
			{
				id: "top",
				type: "table",
				title: "Top",
				grid: { x: 6, y: 1, w: 12, h: 8 },
				query: {
					group_by: ["country"],
					metrics: [{ key: "orders", aggregation: "count" }],
					source: "events",
					order_by: { by: "orders", direction: "desc" },
				},
				display: { format: "number" },
			},
		],
	})

	test("parses the stored canonical shape and a row can be toggled", () => {
		const { panels } = parseDashboardDefinition(storedShape())
		expect(panels[0]).toMatchObject({ collapsed: false })
		expect(effectiveCollapsedRows(panels, new Set())).toEqual(new Set())
		expect(effectiveCollapsedRows(panels, new Set(["overview"]))).toEqual(
			new Set(["overview"])
		)
	})

	test("rejects a row without collapsed instead of defaulting it", () => {
		const raw = storedShape()
		delete (raw.panels[0] as Record<string, unknown>).collapsed
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})

	test("rejects a data panel without a query", () => {
		const raw = storedShape()
		delete (raw.panels[1] as Record<string, unknown>).query
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})

	test("rejects a definition without the document defaults", () => {
		const withoutRefresh = storedShape() as Record<string, unknown>
		delete withoutRefresh.refresh
		expect(() => parseDashboardDefinition(withoutRefresh)).toThrow(ApiError)
		const withoutCrosshair = storedShape() as Record<string, unknown>
		delete withoutCrosshair.shared_crosshair
		expect(() => parseDashboardDefinition(withoutCrosshair)).toThrow(ApiError)
	})

	test("rejects a panel of an unknown type", () => {
		const raw = structuredClone(starterDefinition) as unknown as {
			panels: Record<string, unknown>[]
		}
		raw.panels[0].type = "gauge"
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})
})
