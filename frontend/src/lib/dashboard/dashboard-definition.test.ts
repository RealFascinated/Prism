import { describe, expect, test } from "bun:test"
import { ApiError } from "@/lib/http/api-error"
import { parseDashboardDefinition } from "@/lib/dashboard/dashboard-definition"
import { starterDefinition } from "@/lib/dashboard/dashboards"
import { dataPanel, rowPanel } from "@/lib/test-support"

describe("parseDashboardDefinition", () => {
	test("returns the same object when the same definition is parsed again", () => {
		const raw = structuredClone(starterDefinition)
		const first = parseDashboardDefinition(raw)
		expect(parseDashboardDefinition(raw)).toBe(first)
	})

	test("rejects a wrong schema version or a query field the schema does not declare", () => {
		const wrongVersion = {
			...structuredClone(starterDefinition),
			schema_version: 1,
		}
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

	test("parses the stored canonical shape with its row and table panel", () => {
		const { panels } = parseDashboardDefinition(storedShape())
		expect(panels[0]).toMatchObject({ collapsed: false })
		expect(panels[2]).toMatchObject({ type: "table" })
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
