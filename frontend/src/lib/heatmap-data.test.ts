import { describe, expect, test } from "bun:test"
import { columnRange, toHeatmapData } from "./heatmap-data"

describe("toHeatmapData", () => {
	test("keeps the cells and finds the busiest one", () => {
		const data = toHeatmapData({
			timestamps: [0, 60],
			value_bounds: [1, 2, 4],
			cells: [
				[0, 0, 5],
				[1, 1, 9],
			],
		})
		expect(data?.cells).toEqual([
			[0, 0, 5],
			[1, 1, 9],
		])
		expect(data?.maxObservations).toBe(9)
	})

	test("has no data without cells or without column edges", () => {
		expect(
			toHeatmapData({ timestamps: [0], value_bounds: [], cells: [] })
		).toBe(undefined)
		expect(toHeatmapData({ timestamps: [0], cells: [[0, 0, 1]] })).toBe(
			undefined
		)
	})
})

describe("columnRange", () => {
	test("is bounded by the edges either side of the column", () => {
		expect(columnRange([1, 2, 4], 1)).toEqual([2, 4])
	})
})
