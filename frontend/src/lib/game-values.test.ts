import { describe, expect, test } from "bun:test"
import { isStale, narrowRows, ratioOf } from "./game-values"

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
