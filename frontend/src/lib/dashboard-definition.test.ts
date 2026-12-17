import { describe, expect, test } from "bun:test"
import { ApiError } from "./api-error"
import { parseDashboardDefinition } from "./dashboard-definition"
import { effectiveCollapsedRows } from "./dashboard-rows"
import { DASHBOARD_SCHEMA_VERSION, starterDefinition } from "./dashboards"
import { dataPanel, rowPanel } from "./test-support"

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
			parseDashboardDefinition({
				schema_version: DASHBOARD_SCHEMA_VERSION,
				panels: [],
			})
		).toThrow(ApiError)
		expect(() =>
			parseDashboardDefinition({
				schema_version: DASHBOARD_SCHEMA_VERSION,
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
		panels: [
			{ ...rowPanel("overview", 0), title: "Server" },
			{
				...dataPanel("players_now", { x: 0, y: 1, w: 6, h: 4 }),
				title: "Players online",
				query: {
					event_name: "server_players_online",
					aggregation: "latest",
					source: "events",
				},
				display: { format: "number", reduce: "last" },
			},
			{
				...dataPanel("top", { x: 6, y: 1, w: 12, h: 8 }, "table"),
				title: "Top",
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
	})

	test("rejects a panel of an unknown type", () => {
		const raw = structuredClone(starterDefinition) as unknown as {
			panels: Record<string, unknown>[]
		}
		raw.panels[0].type = "gauge"
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})
})

describe("parseDashboardDefinition actors panels", () => {
	test("accepts an actors panel with its actor fields", () => {
		const raw = structuredClone(starterDefinition)
		const panel = raw.panels[0]
		if (panel.type === "row") {
			throw new Error("the starter starts with a data panel")
		}
		panel.query = {
			source: "actors",
			actor_kind: "player",
			aggregation: "retention",
			stream: "backend",
			horizon_days: [7],
			acquisition_dimension: "channel",
			acquisition_value: { present: false },
		}
		const parsed = parseDashboardDefinition(raw)
		const query =
			parsed.panels[0].type === "row" ? undefined : parsed.panels[0].query
		expect(query?.horizon_days).toEqual([7])
		expect(query?.acquisition_value).toEqual({ present: false })
	})

	test("rejects a query field the dashboard schema does not declare", () => {
		const raw = structuredClone(starterDefinition)
		const panel = raw.panels[0]
		if (panel.type === "row") {
			throw new Error("the starter starts with a data panel")
		}
		panel.query = { ...panel.query, from: "now-1h" } as typeof panel.query
		expect(() => parseDashboardDefinition(raw)).toThrow(ApiError)
	})
})
