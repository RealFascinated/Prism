import { describe, expect, test } from "bun:test"
import {
	formatChange,
	showsComparison,
	staleStatSince,
	statReduceProblem,
	statValue,
} from "./stat"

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

describe("statValue last", () => {
	const hourly = (values: (number | null)[]) =>
		({
			from: "a",
			to: "b",
			elapsed_ms: 1,
			timestamps: [0, 3600, 7200],
			series: [{ group: {}, values }],
		}) as never

	test("skips the bucket that is still filling", () => {
		expect(statValue(hourly([5, 8, 1]), "last", 7500)).toBe(8)
	})

	test("keeps the last bucket once the range ends on its boundary", () => {
		expect(statValue(hourly([5, 8, 1]), "last", 10800)).toBe(1)
	})

	test("falls back to the filling bucket when nothing finished has a value", () => {
		expect(statValue(hourly([null, null, 3]), "last", 7500)).toBe(3)
	})

	test("other reductions keep every bucket", () => {
		expect(statValue(hourly([5, 8, 1]), "sum", 7500)).toBe(14)
	})
})

describe("statReduceProblem", () => {
	test("allows sum and avg only over count and sum", () => {
		expect(statReduceProblem({ aggregation: "count" }, "sum")).toBeNull()
		expect(statReduceProblem({ aggregation: "sum" }, "avg")).toBeNull()
		expect(
			statReduceProblem({ aggregation: "unique_actors" }, "sum")
		).not.toBeNull()
		expect(statReduceProblem({ aggregation: "p95" }, "avg")).not.toBeNull()
		expect(
			statReduceProblem({ aggregation: "sum", inner: {} }, "sum")
		).not.toBeNull()
	})

	test("allows picking a bucket and the whole-range metrics form", () => {
		expect(
			statReduceProblem({ aggregation: "unique_actors" }, "last")
		).toBeNull()
		expect(statReduceProblem({ aggregation: "avg" }, "max")).toBeNull()
		expect(statReduceProblem({ metrics: [] }, "sum")).toBeNull()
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

describe("staleStatSince", () => {
	const gauge = (values: (number | null)[]) =>
		({
			from: "a",
			to: "b",
			elapsed_ms: 1,
			timestamps: [0, 3600, 7200, 10800, 14400],
			series: [{ group: {}, values }],
		}) as never

	test("flags a last value from an old bucket of a gauge", () => {
		expect(
			staleStatSince(
				gauge([5, null, null, null, null]),
				"last",
				"latest",
				18000
			)
		).toBe(0)
	})

	test("a recent value, a count or another reduce is never stale", () => {
		expect(
			staleStatSince(
				gauge([null, null, null, 5, null]),
				"last",
				"latest",
				18000
			)
		).toBeNull()
		expect(
			staleStatSince(gauge([5, null, null, null, null]), "last", "count", 18000)
		).toBeNull()
		expect(
			staleStatSince(gauge([5, null, null, null, null]), "max", "latest", 18000)
		).toBeNull()
		expect(
			staleStatSince(
				gauge([null, null, null, null, null]),
				"last",
				"latest",
				18000
			)
		).toBeNull()
	})
})
