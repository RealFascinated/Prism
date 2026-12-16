import { describe, expect, test } from "bun:test"
import {
	columnFormat,
	formatGroupValue,
	formatMetricValue,
	humanize,
	panelFormat,
	pruneDisplay,
	seriesName,
	withColumnLabel,
} from "./display"

describe("group values", () => {
	test("humanize replaces separators and capitalises", () => {
		expect(humanize("daily_claim")).toBe("Daily claim")
		expect(humanize("shop-sell.item")).toBe("Shop sell item")
	})

	test("a chosen label beats the value format", () => {
		const display = {
			value_format: "humanize" as const,
			value_labels: { daily_claim: "Daily bonus" },
		}
		expect(formatGroupValue("daily_claim", display)).toBe("Daily bonus")
		expect(formatGroupValue("crate_open", display)).toBe("Crate open")
		expect(formatGroupValue("crate_open", undefined)).toBe("crate_open")
	})

	test("series names use mapped group values", () => {
		const display = { value_labels: { java: "Java edition" } }
		expect(seriesName({ platform: "java", world: "nether" }, display)).toBe(
			"Java edition, nether"
		)
		expect(seriesName({}, display)).toBe("All events")
		expect(seriesName({}, undefined, "http_requests")).toBe("http_requests")
		expect(seriesName({}, { series_name: "Requests" }, "http_requests")).toBe(
			"Requests"
		)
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

	test("a display name replaces All events when there are no groups", () => {
		const display = { series_name: "Signups" }
		expect(seriesName({}, display)).toBe("Signups")
		expect(seriesName(undefined, display)).toBe("Signups")
		expect(seriesName({ platform: "java" }, display)).toBe("java")
	})

	test("pruneDisplay keeps a display name and drops an empty one", () => {
		expect(pruneDisplay({ series_name: "Signups" })).toEqual({
			series_name: "Signups",
		})
		expect(pruneDisplay({ series_name: "" })).toBeUndefined()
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
	test("a column format beats the panel's, which beats plain numbers", () => {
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
	})

	test("a column inherits the table format and decimals one at a time", () => {
		const display = {
			format: "cpu_cores" as const,
			decimals: 2,
			columns: { usage: { format: "ratio" as const }, other: { decimals: 0 } },
		}
		expect(columnFormat(display, "usage")).toEqual({ id: "ratio", decimals: 2 })
		expect(columnFormat(display, "other")).toEqual({
			id: "cpu_cores",
			decimals: 0,
		})
		expect(columnFormat(display, "missing")).toEqual({
			id: "cpu_cores",
			decimals: 2,
		})
	})

	test("formats values and shows a dash for none", () => {
		expect(
			formatMetricValue(45.23, { id: "percent", decimals: 1 }, "en-US")
		).toBe("45.2%")
		expect(formatMetricValue(1234.5678, { id: "number" }, "en-US")).toBe(
			"1,235"
		)
		expect(
			formatMetricValue(18.433333333333334, { id: "number" }, "en-US")
		).toBe("18.43")
		expect(formatMetricValue(null, { id: "number" }, "en-US")).toBe("–")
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

describe("pruneDisplay reduce", () => {
	test("drops the default reduce and keeps others", () => {
		expect(pruneDisplay({ reduce: "last" })).toBeUndefined()
		expect(pruneDisplay({ reduce: "sum" })).toEqual({ reduce: "sum" })
	})
})

describe("pruneDisplay smooth", () => {
	test("drops false and keeps true", () => {
		expect(pruneDisplay({ smooth: false })).toBeUndefined()
		expect(pruneDisplay({ smooth: true })).toEqual({ smooth: true })
	})
})

describe("pruneDisplay pie options", () => {
	test("drops the defaults and keeps the rest", () => {
		expect(pruneDisplay({ donut: true, max_slices: 8 })).toBeUndefined()
		expect(
			pruneDisplay({
				donut: false,
				legend: "hidden",
				show_values: "percent",
				max_slices: 5,
			})
		).toEqual({
			donut: false,
			legend: "hidden",
			show_values: "percent",
			max_slices: 5,
		})
	})
})
