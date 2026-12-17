import { describe, expect, test } from "bun:test"
import { isStale, narrowRows, ratioOf, summarizeSeries } from "./game-values"

describe("ratioOf", () => {
	test.each([
		[null, 10, null],
		[5, null, null],
		[0, 0, null],
		[1, 4, 0.25],
	])("divides known counts and is null otherwise (%p / %p)", (numerator, denominator, expected) => {
		expect(ratioOf(numerator, denominator)).toBe(expected)
	})
})

describe("isStale", () => {
	const now = Date.UTC(2026, 0, 1, 12)
	const newest = now / 1000 - 600

	test("is stale only when the newest data is older than the threshold, and never when unknown", () => {
		expect(isStale(newest, now, 300_000)).toBe(true)
		expect(isStale(newest, now, 900_000)).toBe(false)
		expect(isStale(null, now, 1)).toBe(false)
	})
})

describe("summarizeSeries", () => {
	test("leaves unknown points out of peak, low and median, and is all null without known points", () => {
		const summary = summarizeSeries([4, null, 2, 6])
		expect(summary.peak).toBe(6)
		expect(summary.low).toBe(2)
		expect(summary.median).toBe(4)
		expect(summarizeSeries([null, null])).toEqual({
			now: null,
			peak: null,
			low: null,
			median: null,
			change: null,
		})
	})

	test("shows an unknown newest point as null, not zero", () => {
		expect(summarizeSeries([3, 5, null]).now).toBeNull()
		expect(summarizeSeries([3, 5]).now).toBe(5)
	})

	test("compares the average with the previous period, and has no change without one", () => {
		expect(summarizeSeries([10, 10], [5, 5]).change).toBe("+100.0%")
		expect(summarizeSeries([10, 10]).change).toBeNull()
	})
})

describe("narrowRows", () => {
	const rows = [{ server: "a" }, { server: "b" }, { server: "c" }]

	test("keeps every row when nothing is selected, and only the selected ones otherwise", () => {
		expect(narrowRows(rows, (row) => row.server, [])).toEqual(rows)
		expect(narrowRows(rows, (row) => row.server, ["b", "c"])).toEqual([
			{ server: "b" },
			{ server: "c" },
		])
	})
})
