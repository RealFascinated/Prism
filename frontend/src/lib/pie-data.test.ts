import { describe, expect, test } from "bun:test"
import { pieTooltipRows, toPieData } from "./pie-data"
import type { TableData } from "./table-data"

function tableOf(rows: TableData["rows"]): TableData {
	return {
		columns: [
			{ key: "type", type: "group" },
			{ key: "value", type: "metric" },
		],
		rows,
		totalRows: rows.length,
		truncated: false,
		elapsedMs: 1,
	}
}

describe("toPieData", () => {
	test("sorts highest first and counts zero and negative values as hidden", () => {
		const data = tableOf([
			["a", 3],
			["b", 10],
			["c", 0],
			["d", null],
			["e", -4],
		])
		const pie = toPieData(data, undefined, "sum")
		expect(pie.slices).toEqual([
			{ name: "b", value: 10 },
			{ name: "a", value: 3 },
		])
		expect(pie.hiddenRows).toBe(2)
	})

	test("folds slices beyond the maximum into Other", () => {
		const data = tableOf([
			["a", 5],
			["b", 4],
			["c", 3],
			["d", 2],
			["e", 1],
		])
		expect(toPieData(data, { max_slices: 3 }, "sum").slices).toEqual([
			{ name: "a", value: 5 },
			{ name: "b", value: 4 },
			{ name: "Other", value: 6 },
		])
	})

	test("keeps eight slices by default", () => {
		const rows = Array.from({ length: 10 }, (_, index) => [
			`g${index}`,
			10 - index,
		])
		const slices = toPieData(tableOf(rows), undefined, "count").slices
		expect(slices).toHaveLength(8)
		expect(slices.at(-1)).toEqual({ name: "Other", value: 3 + 2 + 1 })
	})

	test("names slices with the value labels and format", () => {
		const data = tableOf([["daily_claim", 2]])
		expect(
			toPieData(data, { value_format: "humanize" }, "count").slices.map(
				(slice) => slice.name
			)
		).toEqual(["Daily claim"])
		expect(
			toPieData(data, { value_labels: { daily_claim: "Claims" } }, "count")
				.slices[0].name
		).toBe("Claims")
	})

	test("a table without a group or metric column has no slices", () => {
		expect(
			toPieData(
				{ ...tableOf([["a", 1]]), columns: [{ key: "value", type: "metric" }] },
				undefined,
				"count"
			).slices
		).toEqual([])
	})

	test("does not add up groups for a metric that cannot be added", () => {
		const data = tableOf([
			["a", 5],
			["b", 4],
			["c", 3],
			["d", 2],
		])
		for (const aggregation of [
			"unique_actors",
			"avg",
			"p95",
			"share_of_cohort",
		]) {
			const pie = toPieData(data, { max_slices: 2 }, aggregation)
			expect(pie.slices).toEqual([
				{ name: "a", value: 5 },
				{ name: "b", value: 4 },
			])
			expect(pie.hiddenRows).toBe(2)
		}
	})

	test("reports a query cut off by its row limit", () => {
		const data = { ...tableOf([["a", 1]]), truncated: true, totalRows: 90 }
		const pie = toPieData(data, undefined, "count")
		expect(pie.truncated).toBe(true)
		expect(pie.totalRows).toBe(90)
	})

	test("a slice with an empty group value is named (none)", () => {
		const pie = toPieData(tableOf([["", 5]]), undefined, "count")
		expect(pie.slices).toEqual([{ name: "(none)", value: 5 }])
	})
})

describe("pieTooltipRows", () => {
	const slices = [
		{ name: "small", value: 1 },
		{ name: "big", value: 3 },
	]

	test("sorts by value and gives each row its share", () => {
		const rows = pieTooltipRows(slices, ["red", "blue"])
		expect(rows.map((row) => row.name)).toEqual(["big", "small"])
		expect(rows.map((row) => row.detail)).toEqual(["75.0%", "25.0%"])
	})

	test("keeps the slice position as the row index and its colour", () => {
		const rows = pieTooltipRows(slices, ["red", "blue"])
		expect(rows[0]).toMatchObject({ seriesIndex: 1, color: "blue" })
	})
})
