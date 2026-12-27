import { describe, expect, test } from "bun:test"
import { narrowRows, ratioOf } from "@/lib/games/game-values"

describe("ratioOf", () => {
	test.each([
		[null, 10, null],
		[5, null, null],
		[0, 0, null],
		[1, 4, 0.25],
	])(
		"divides known counts and is null otherwise (%p / %p)",
		(numerator, denominator, expected) => {
			expect(ratioOf(numerator, denominator)).toBe(expected)
		}
	)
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
