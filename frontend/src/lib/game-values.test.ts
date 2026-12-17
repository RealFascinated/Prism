import { describe, expect, test } from "bun:test"
import {
	hasPreset,
	isStale,
	narrowRows,
	ratioOf,
	summarizeSeries,
} from "./game-values"

describe("ratioOf", () => {
	test("is null when the numerator is unknown", () => {
		expect(ratioOf(null, 10)).toBeNull()
	})

	test("is null when the denominator is unknown or zero, never 0", () => {
		expect(ratioOf(5, null)).toBeNull()
		expect(ratioOf(0, 0)).toBeNull()
	})

	test("divides known counts", () => {
		expect(ratioOf(1, 4)).toBe(0.25)
	})
})

describe("isStale", () => {
	const now = Date.UTC(2026, 0, 1, 12)
	const newest = now / 1000 - 600

	test("is stale only when the newest data is older than the threshold", () => {
		expect(isStale(newest, now, 300_000)).toBe(true)
		expect(isStale(newest, now, 900_000)).toBe(false)
	})

	test("is not stale when the newest time is unknown", () => {
		expect(isStale(null, now, 1)).toBe(false)
	})
})

describe("hasPreset", () => {
	test("is false for an absent preset", () => {
		expect(hasPreset([{ id: "a" }], "b")).toBe(false)
	})

	test("is true for a listed preset", () => {
		expect(hasPreset([{ id: "a" }], "a")).toBe(true)
	})
})

describe("summarizeSeries", () => {
	test("leaves unknown points out of peak, low, median and the average", () => {
		const summary = summarizeSeries([4, null, 2, 6])
		expect(summary.peak).toBe(6)
		expect(summary.low).toBe(2)
		expect(summary.median).toBe(4)
	})

	test("shows an unknown newest point as null, not zero", () => {
		expect(summarizeSeries([3, 5, null]).now).toBeNull()
		expect(summarizeSeries([3, 5]).now).toBe(5)
	})

	test("is all null for a series with no known points", () => {
		expect(summarizeSeries([null, null])).toEqual({
			now: null,
			peak: null,
			low: null,
			median: null,
			change: null,
		})
	})

	test("compares the average with the previous period", () => {
		expect(summarizeSeries([10, 10], [5, 5]).change).toBe("+100.0%")
	})

	test("has no change without a previous period", () => {
		expect(summarizeSeries([10, 10]).change).toBeNull()
	})
})

describe("narrowRows", () => {
	const rows = [{ server: "a" }, { server: "b" }, { server: "c" }]

	test("keeps every row when nothing is selected", () => {
		expect(narrowRows(rows, (row) => row.server, [])).toEqual(rows)
	})

	test("keeps only the selected values", () => {
		expect(narrowRows(rows, (row) => row.server, ["b", "c"])).toEqual([
			{ server: "b" },
			{ server: "c" },
		])
	})
})
