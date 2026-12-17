import { describe, expect, test } from "bun:test"
import { nextSort, sortRows, toTableData } from "./table-data"

describe("toTableData", () => {
	test("uses a table response as it is", () => {
		const data = toTableData(
			{
				from: "a",
				to: "b",
				elapsed_ms: 12,
				columns: [
					{ key: "action", type: "group" },
					{ key: "players", type: "metric" },
				],
				rows: [["claim", 3]],
				total_rows: 20,
				truncated: true,
			},
			undefined
		)
		expect(data).toMatchObject({
			totalRows: 20,
			truncated: true,
			elapsedMs: 12,
		})
	})

	test("turns a time series into group columns and one value", () => {
		const data = toTableData(
			{
				from: "a",
				to: "b",
				elapsed_ms: 5,
				series: [
					{ group: { country: "NL" }, values: [1, 2] },
					{ group: { country: "DE" }, values: [5, 5] },
				],
			},
			"sum"
		)
		expect(data.columns.map((column) => column.key)).toEqual([
			"country",
			"value",
		])
		expect(data.rows).toEqual([
			["DE", 10],
			["NL", 3],
		])
	})
})

describe("sorting", () => {
	const rows = [
		["b", 2],
		["a", null],
		["c", 9],
	]

	test("numbers go highest first, text lowest first, then back, then off", () => {
		const first = nextSort(undefined, 1, "metric")
		expect(first).toEqual({ column: 1, direction: "desc" })
		expect(nextSort(first, 1, "metric")).toEqual({
			column: 1,
			direction: "asc",
		})
		expect(
			nextSort({ column: 1, direction: "asc" }, 1, "metric")
		).toBeUndefined()
	})

	test("nulls stay last in both directions", () => {
		expect(
			sortRows(rows, { column: 1, direction: "desc" }, "en-US").map(
				(row) => row[0]
			)
		).toEqual(["c", "b", "a"])
		expect(
			sortRows(rows, { column: 1, direction: "asc" }, "en-US").map(
				(row) => row[0]
			)
		).toEqual(["b", "c", "a"])
		expect(sortRows(rows, undefined, "en-US")).toBe(rows)
	})
})

describe("toTableData with actor coverage", () => {
	const coverage = {
		revision: 1,
		status: "partial" as const,
		gaps: [],
	}

	test("a total over a series with an unavailable bucket is unavailable", () => {
		const data = toTableData(
			{
				from: "2026-01-01T00:00:00Z",
				to: "2026-01-03T00:00:00Z",
				elapsed_ms: 1,
				timestamps: [1, 2, 3],
				series: [{ group: {}, values: [null, 4, 5] as number[] }],
				coverage,
			},
			"new_actors"
		)
		expect(data.rows[0][0]).toBeNull()
	})

	test("latest keeps the last available value", () => {
		const data = toTableData(
			{
				from: "2026-01-01T00:00:00Z",
				to: "2026-01-03T00:00:00Z",
				elapsed_ms: 1,
				timestamps: [1, 2, 3],
				series: [{ group: {}, values: [null, 4, null] as number[] }],
				coverage,
			},
			"latest"
		)
		expect(data.rows[0][0]).toBe(4)
	})

	test("a response without coverage still adds up its present buckets", () => {
		const data = toTableData(
			{
				from: "2026-01-01T00:00:00Z",
				to: "2026-01-03T00:00:00Z",
				elapsed_ms: 1,
				timestamps: [1, 2, 3],
				series: [{ group: {}, values: [null, 4, 5] as number[] }],
			},
			"count"
		)
		expect(data.rows[0][0]).toBe(9)
	})
})
