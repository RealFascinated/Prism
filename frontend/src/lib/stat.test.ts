import { describe, expect, test } from "bun:test"
import {
	finishedBucketCount,
	formatChange,
	showsComparison,
	statReduceProblem,
	statValue,
	undercountsWhileFilling,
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

describe("undercountsWhileFilling", () => {
	test("is true only for additive queries over raw events", () => {
		expect(undercountsWhileFilling({ aggregation: "count" })).toBe(true)
		expect(undercountsWhileFilling({ aggregation: "sum" })).toBe(true)
		expect(undercountsWhileFilling({ aggregation: "unique_actors" })).toBe(true)
		expect(undercountsWhileFilling({ aggregation: "latest" })).toBe(false)
		expect(undercountsWhileFilling({ aggregation: "rate" })).toBe(false)
		expect(undercountsWhileFilling({ aggregation: "p95" })).toBe(false)
		expect(
			undercountsWhileFilling({
				aggregation: "sum",
				inner: { aggregation: "latest" },
			})
		).toBe(false)
	})
})

describe("statValue last in a filling bucket", () => {
	const hourly = (values: (number | null)[]) =>
		({
			from: "a",
			to: "b",
			elapsed_ms: 1,
			timestamps: [0, 3600, 7200],
			series: [{ group: {}, values }],
		}) as never
	const rangeEnd = (query: Parameters<typeof undercountsWhileFilling>[0]) =>
		undercountsWhileFilling(query) ? 7500 : undefined

	test("sum with an inner latest returns the filling bucket", () => {
		const query = { aggregation: "sum", inner: { aggregation: "latest" } }
		expect(statValue(hourly([0, 0, 86]), "last", rangeEnd(query))).toBe(86)
	})

	test("a plain count still skips the filling bucket", () => {
		expect(
			statValue(hourly([5, 8, 1]), "last", rangeEnd({ aggregation: "count" }))
		).toBe(8)
	})

	test("latest uses the newest bucket", () => {
		expect(
			statValue(hourly([5, 8, 1]), "last", rangeEnd({ aggregation: "latest" }))
		).toBe(1)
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

describe("statReduceProblem with rate", () => {
	test("rejects sum and allows the other reductions", () => {
		expect(statReduceProblem({ aggregation: "rate" }, "sum")).not.toBeNull()
		for (const reduce of ["avg", "last", "first", "min", "max"] as const) {
			expect(statReduceProblem({ aggregation: "rate" }, reduce)).toBeNull()
		}
	})
})

describe("undercountsWhileFilling for metrics queries", () => {
	const metric = (aggregation: string) => ({
		source: "metrics",
		metric: "m",
		aggregation,
	})

	test("sums of deltas undercount a bucket that is still filling, rates do not", () => {
		expect(undercountsWhileFilling(metric("sum"))).toBe(true)
		expect(undercountsWhileFilling(metric("rate"))).toBe(false)
	})

	test("latest, averages, extremes and percentiles are valid in a partial bucket", () => {
		for (const aggregation of [
			"latest",
			"avg",
			"min",
			"max",
			"p50",
			"p90",
			"p95",
			"p99",
		]) {
			expect(undercountsWhileFilling(metric(aggregation))).toBe(false)
		}
	})
})

describe("statReduceProblem for metrics queries", () => {
	test("only sums can be added or averaged", () => {
		expect(statReduceProblem({ aggregation: "sum" }, "sum")).toBeNull()
		expect(statReduceProblem({ aggregation: "p95" }, "avg")).not.toBeNull()
		expect(statReduceProblem({ aggregation: "latest" }, "sum")).not.toBeNull()
		expect(statReduceProblem({ aggregation: "latest" }, "last")).toBeNull()
	})
})

describe("statValue with leading gaps", () => {
	const leadingGaps = {
		timestamps: [0, 60, 120, 180],
		series: [{ group: {}, values: [null, null, 2, 0] }],
	} as unknown as Parameters<typeof statValue>[0]

	test("avg, min and first ignore the buckets before the first data point", () => {
		expect(statValue(leadingGaps, "avg")).toBe(1)
		expect(statValue(leadingGaps, "min")).toBe(0)
		expect(statValue(leadingGaps, "first")).toBe(2)
	})

	test("sum is unaffected", () => {
		expect(statValue(leadingGaps, "sum")).toBe(2)
	})
})

describe("finishedBucketCount", () => {
	const hourly = [0, 3600, 7200]

	test("drops the bucket that ends after the range", () => {
		expect(finishedBucketCount(hourly, 7500)).toBe(2)
	})

	test("keeps every bucket when the range ends on a bucket boundary", () => {
		expect(finishedBucketCount(hourly, 10800)).toBe(3)
		expect(finishedBucketCount(hourly, undefined)).toBe(3)
	})

	test("keeps a lone unfinished bucket", () => {
		expect(finishedBucketCount([0], 100)).toBe(1)
	})
})

describe("statValue with actor coverage", () => {
	const coverage = { revision: 1, status: "partial" as const, gaps: [] }
	const actorResponse = (values: (number | null)[]) =>
		({ ...(response(values) as object), coverage }) as never

	test("a sum or average with an unavailable bucket is unavailable", () => {
		expect(statValue(actorResponse([null, 2, 3]), "sum")).toBeNull()
		expect(statValue(actorResponse([null, 2, 3]), "avg")).toBeNull()
	})

	test("the last value is still the last available one", () => {
		expect(statValue(actorResponse([null, 2, 3]), "last")).toBe(3)
	})

	test("without coverage a sum skips empty buckets as before", () => {
		expect(statValue(response([null, 2, 3]), "sum")).toBe(5)
	})
})
