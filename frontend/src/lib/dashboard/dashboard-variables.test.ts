import { describe, expect, test } from "bun:test"
import { type DataPanel, isRow } from "@/lib/dashboard/dashboards"
import {
	countVariableUses,
	renameVariableUses,
} from "@/lib/dashboard/dashboard-variables"
import { dataPanel } from "@/lib/test-support"

const basePanel = (query: DataPanel["query"]): DataPanel => ({
	...dataPanel("p", { x: 0, y: 0, w: 12, h: 8 }, "timeseries"),
	title: "Signups",
	query,
})

describe("variable helpers", () => {
	const panels = [
		basePanel({
			event_name: "x",
			aggregation: "count",
			filters: [{ property: "country", op: "eq", value: "${country}" }],
		}),
		basePanel({ event_name: "y", aggregation: "count" }),
	]
	const cohortPanel = (): DataPanel =>
		basePanel({
			event_name: "purchase",
			aggregation: "count",
			cohort: {
				event_name: "signup",
				filters: [{ property: "region", op: "eq", value: "${region}" }],
			},
		})

	test("counts variables read by filters and cohort filters, and renames them there", () => {
		expect(countVariableUses(panels, "country")).toBe(1)
		expect(countVariableUses(panels, "other")).toBe(0)
		expect(countVariableUses([cohortPanel()], "region")).toBe(1)
		const [renamed] = renameVariableUses([cohortPanel()], "region", "area")
		expect(
			isRow(renamed) ? null : renamed.query.cohort?.filters?.[0].value
		).toBe("${area}")
	})
})
