import { describe, expect, test } from "bun:test"
import { formatChange, showsComparison, statValue } from "./stat"

const response = (values: (number | null)[]) =>
	({
		from: "a",
		to: "b",
		elapsed_ms: 1,
		timestamps: [],
		series: [{ group: {}, values }],
	}) as never

describe("statValue", () => {
	const values = response([null, 4, 2, 9, null, 6])

	test("reduces the buckets as asked", () => {
		expect(statValue(values, "last")).toBe(6)
		expect(statValue(values, "first")).toBe(4)
		expect(statValue(values, "sum")).toBe(21)
		expect(statValue(values, "avg")).toBe(5.25)
		expect(statValue(values, "min")).toBe(2)
		expect(statValue(values, "max")).toBe(9)
	})

	test("reads the one cell of a table response", () => {
		const table = (cell: unknown) =>
			({
				from: "a",
				to: "b",
				elapsed_ms: 1,
				columns: [{ key: "m", type: "metric" }],
				rows: [[cell]],
			}) as never
		expect(statValue(table(42), "last")).toBe(42)
		expect(statValue(table(null), "last")).toBeNull()
	})

	test("has no value without data", () => {
		expect(statValue(response([null, null]), "sum")).toBeNull()
	})
})

describe("formatChange", () => {
	test("shows a signed percentage", () => {
		expect(formatChange(150, 100)).toBe("+50.0%")
		expect(formatChange(50, 100)).toBe("−50.0%")
	})

	test("hides the comparison without a usable previous value", () => {
		expect(formatChange(10, null)).toBeNull()
		expect(formatChange(10, 0)).toBeNull()
		expect(formatChange(null, 5)).toBeNull()
	})

	test("caps huge changes", () => {
		expect(formatChange(36997, 12)).toBe("+>999%")
		expect(formatChange(0, 100)).toBe("−100.0%")
	})
})

describe("showsComparison", () => {
	test("hides the comparison only for last", () => {
		expect(showsComparison("last")).toBe(false)
		for (const reduce of ["first", "sum", "avg", "min", "max"] as const) {
			expect(showsComparison(reduce)).toBe(true)
		}
	})
})
