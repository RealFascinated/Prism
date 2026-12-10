import { describe, expect, test } from "bun:test"
import { toPieSlices } from "./pie-data"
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

describe("toPieSlices", () => {
	test("sorts highest first and drops empty values", () => {
		const data = tableOf([
			["a", 3],
			["b", 10],
			["c", 0],
			["d", null],
		])
		expect(toPieSlices(data, undefined)).toEqual([
			{ name: "b", value: 10 },
			{ name: "a", value: 3 },
		])
	})

	test("folds slices beyond the maximum into Other", () => {
		const data = tableOf([
			["a", 5],
			["b", 4],
			["c", 3],
			["d", 2],
			["e", 1],
		])
		expect(toPieSlices(data, { max_slices: 3 })).toEqual([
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
		const slices = toPieSlices(tableOf(rows), undefined)
		expect(slices).toHaveLength(8)
		expect(slices.at(-1)).toEqual({ name: "Other", value: 3 + 2 + 1 })
	})

	test("names slices with the value labels and format", () => {
		const data = tableOf([["daily_claim", 2]])
		expect(
			toPieSlices(data, { value_format: "humanize" }).map((slice) => slice.name)
		).toEqual(["Daily claim"])
		expect(
			toPieSlices(data, { value_labels: { daily_claim: "Claims" } })[0].name
		).toBe("Claims")
	})

	test("a table without a group or metric column has no slices", () => {
		expect(
			toPieSlices(
				{ ...tableOf([["a", 1]]), columns: [{ key: "value", type: "metric" }] },
				undefined
			)
		).toEqual([])
	})
})
