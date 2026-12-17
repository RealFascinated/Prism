import { describe, expect, test } from "bun:test"
import { ApiError } from "./api-error"
import { parseDashboardDefinition } from "./dashboard-definition"
import { effectiveCollapsedRows } from "./dashboard-rows"
import { starterDefinition } from "./dashboards"
import { dataPanel, rowPanel } from "./test-support"

describe("parseDashboardDefinition", () => {
	test("accepts a valid definition and returns the same object again", () => {
		const raw = structuredClone(starterDefinition)
		const first = parseDashboardDefinition(raw)
		expect(first.panels).toHaveLength(1)
		expect(parseDashboardDefinition(raw)).toBe(first)
	})

	test("rejects a wrong schema version or a query field the schema does not declare", () => {
		const wrongVersion = { ...structuredClone(starterDefinition), schema_version: 1 }
		expect(() => parseDashboardDefinition(wrongVersion)).toThrow(ApiError)

		const raw = structuredClone(starterDefinition)
		const panel = raw.panels[0]
		if (panel.type === "row") {
			throw new Error("the starter starts with a data panel")
		}
		panel.query = { ...panel.query, from: "now-1h" } as typeof panel.query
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
})
