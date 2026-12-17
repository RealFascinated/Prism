import { describe, expect, test } from "bun:test"
import {
	columnFormat,
	formatGroupValue,
	humanize,
	panelFormat,
	pruneDisplay,
	seriesName,
	withColumnLabel,
} from "./display"

describe("group values", () => {
	test("humanize replaces separators and capitalises, and a chosen label beats the value format", () => {
		expect(humanize("daily_claim")).toBe("Daily claim")
		expect(humanize("shop-sell.item")).toBe("Shop sell item")

		const display = {
			value_format: "humanize" as const,
			value_labels: { daily_claim: "Daily bonus" },
		}
		expect(formatGroupValue("daily_claim", display)).toBe("Daily bonus")
		expect(formatGroupValue("crate_open", display)).toBe("Crate open")
		expect(formatGroupValue("crate_open", undefined)).toBe("crate_open")
	})

	test("series names use mapped group values, and a display name replaces All events when there are no groups", () => {
		const display = { value_labels: { java: "Java edition" } }
		expect(seriesName({ platform: "java", world: "nether" }, display)).toBe(
			"Java edition, nether"
		)
		expect(seriesName({}, display)).toBe("All events")
		expect(seriesName({}, undefined, "http_requests")).toBe("http_requests")
		expect(seriesName({}, { series_name: "Requests" }, "http_requests")).toBe(
			"Requests"
		)

		const named = { series_name: "Signups" }
		expect(seriesName({}, named)).toBe("Signups")
		expect(seriesName(undefined, named)).toBe("Signups")
		expect(seriesName({ platform: "java" }, named)).toBe("java")
	})

	test("multi-aggregation series are named by their key label", () => {
		const display = {
			columns: { p95: { label: "95th percentile" } },
			value_labels: { java: "Java edition" },
		}
		expect(seriesName({}, display, undefined, "p95")).toBe("95th percentile")
		expect(seriesName({}, display, undefined, "p50")).toBe("p50")
		expect(seriesName({ platform: "java" }, display, undefined, "p95")).toBe(
			"Java edition, 95th percentile"
		)
		expect(seriesName({}, { series_name: "Latency" }, undefined, "p50")).toBe(
			"p50"
		)
	})

	test("an empty group value reads (none), never All events", () => {
		expect(formatGroupValue("", undefined)).toBe("(none)")
		expect(seriesName({ platform: "" }, undefined)).toBe("(none)")
		expect(seriesName({ platform: "", world: "nether" }, undefined)).toBe(
			"(none), nether"
		)
		expect(
			seriesName({ platform: "" }, { value_labels: { "": "Unknown" } })
		).toBe("Unknown")
	})
})

describe("metric values", () => {
	test("a column format beats the panel's, which beats plain numbers, and a column inherits the table format and decimals one at a time", () => {
		const display = {
			format: "bytes" as const,
			decimals: 1,
			columns: { size: { format: "percent" as const, decimals: 0 } },
		}
		expect(columnFormat(display, "size")).toEqual({
			id: "percent",
			decimals: 0,
		})
		expect(columnFormat(display, "other")).toEqual({ id: "bytes", decimals: 1 })
		expect(columnFormat(undefined, "other")).toEqual({
			id: "number",
			decimals: undefined,
		})
		expect(panelFormat(display)).toEqual({ id: "bytes", decimals: 1 })

		const tableDisplay = {
			format: "cpu_cores" as const,
			decimals: 2,
			columns: { usage: { format: "ratio" as const }, other: { decimals: 0 } },
		}
		expect(columnFormat(tableDisplay, "usage")).toEqual({
			id: "ratio",
			decimals: 2,
		})
		expect(columnFormat(tableDisplay, "other")).toEqual({
			id: "cpu_cores",
			decimals: 0,
		})
		expect(columnFormat(tableDisplay, "missing")).toEqual({
			id: "cpu_cores",
			decimals: 2,
		})
	})
})

describe("renaming", () => {
	test("sets and clears a column label", () => {
		const labelled = withColumnLabel(undefined, "players", "People")
		expect(labelled).toEqual({ columns: { players: { label: "People" } } })
		expect(
			withColumnLabel(
				{ columns: { players: { label: "People", decimals: 1 } } },
				"players",
				""
			)
		).toEqual({ columns: { players: { decimals: 1 } } })
		expect(withColumnLabel(labelled, "players", "")).toBeUndefined()
	})
})

describe("pruneDisplay", () => {
	type Display = Parameters<typeof pruneDisplay>[0]
	type Pruned = ReturnType<typeof pruneDisplay>

	test.each<[Display, Pruned]>([
		[{ series_name: "Signups" }, { series_name: "Signups" }],
		[{ series_name: "" }, undefined],
		[{ reduce: "last" }, undefined],
		[{ reduce: "sum" }, { reduce: "sum" }],
		[{ smooth: false }, undefined],
		[{ smooth: true }, { smooth: true }],
		[{ donut: true, max_slices: 8 }, undefined],
		[
			{ donut: false, legend: "hidden", show_values: "percent", max_slices: 5 },
			{ donut: false, legend: "hidden", show_values: "percent", max_slices: 5 },
		],
	])("drops defaults and empty values, keeps the rest (%#)", (display, expected) => {
		expect(pruneDisplay(display)).toEqual(expected)
	})
})
