import { describe, expect, test } from "bun:test"
import {
	capTooltipRows,
	isWithinSnapReach,
	lineDataWithPartialEnd,
	linePointSymbol,
	pickHoveredSeries,
	populatedPoints,
	stackSpans,
} from "@/lib/charts/time-series-points"

describe("populatedPoints", () => {
	test("drops empty buckets, converts to milliseconds and treats missing trailing values as empty", () => {
		expect(populatedPoints([10, 20, 30], [1, null, 3])).toEqual([
			{ value: [10000, 1] },
			{ value: [30000, 3] },
		])
		expect(populatedPoints([1, 2], [4])).toEqual([{ value: [1000, 4] }])
	})
})

describe("linePointSymbol", () => {
	test("draws every point of a sparse line and only isolated points of a dense one", () => {
		expect(linePointSymbol(12)).toBe("circle")
		expect(linePointSymbol(13)).toBe("none")
		expect(linePointSymbol(13, true)).toBe("circle")
	})
})

describe("lineDataWithPartialEnd", () => {
	test("breaks the line before a partial last point so its segment can be drawn dashed", () => {
		const points = populatedPoints([10, 20, 30], [1, 2, 3])
		expect(lineDataWithPartialEnd(points, true)).toEqual([
			[10000, 1],
			[20000, 2],
			[30000, null],
			[30000, 3],
		])
	})

	test("keeps the line whole when the last point is not partial or is the only point", () => {
		const points = populatedPoints([10, 20], [1, 2])
		expect(lineDataWithPartialEnd(points, false)).toEqual([
			[10000, 1],
			[20000, 2],
		])
		expect(lineDataWithPartialEnd(populatedPoints([10], [1]), true)).toEqual([
			[10000, 1],
		])
	})
})

describe("isWithinSnapReach", () => {
	test("reaches half a bucket, is capped for wide buckets and floored for tiny ones, and rejects a lone far point", () => {
		expect(isWithinSnapReach(10, 24)).toBe(true)
		expect(isWithinSnapReach(13, 24)).toBe(false)
		expect(isWithinSnapReach(250, 500)).toBe(false)
		expect(isWithinSnapReach(4, 2)).toBe(true)
		expect(isWithinSnapReach(100, 2)).toBe(false)
		expect(isWithinSnapReach(400, 30)).toBe(false)
	})
})

describe("pickHoveredSeries", () => {
	test("picks the point nearest the pointer", () => {
		const candidates = [
			{ seriesIndex: 0, top: 10, bottom: 10 },
			{ seriesIndex: 1, top: 50, bottom: 50 },
			{ seriesIndex: 2, top: 90, bottom: 90 },
		]
		expect(pickHoveredSeries(candidates, 45)).toBe(1)
		expect(pickHoveredSeries(candidates, 0)).toBe(0)
		expect(pickHoveredSeries(candidates, 200)).toBe(2)
	})

	test("prefers the segment that contains the pointer", () => {
		const candidates = [
			{ seriesIndex: 0, top: 80, bottom: 100 },
			{ seriesIndex: 1, top: 20, bottom: 80 },
		]
		expect(pickHoveredSeries(candidates, 79)).toBe(1)
		expect(pickHoveredSeries(candidates, 90)).toBe(0)
	})
})

describe("stackSpans", () => {
	test("stacks positives from zero and skips missing values", () => {
		expect(stackSpans([2, null, 3])).toEqual([[0, 2], null, [2, 5]])
	})

	test("stacks negatives separately", () => {
		expect(stackSpans([2, -1, 3, -2])).toEqual([
			[0, 2],
			[0, -1],
			[2, 5],
			[-1, -3],
		])
	})
})

describe("capTooltipRows", () => {
	const rows = Array.from({ length: 20 }, (_, seriesIndex) => ({ seriesIndex }))

	test("lists everything under the limit, and works without a highlighted row", () => {
		expect(capTooltipRows(rows.slice(0, 5), 0, 15)).toEqual({
			shown: rows.slice(0, 5),
			hidden: 0,
		})
		expect(capTooltipRows(rows, undefined, 15).shown).toEqual(rows.slice(0, 15))
	})

	test("collapses rows past the limit", () => {
		const result = capTooltipRows(rows, 2, 15)
		expect(result.shown).toEqual(rows.slice(0, 15))
		expect(result.hidden).toBe(5)
	})

	test("keeps a highlighted row beyond the limit visible in place of the last one", () => {
		const result = capTooltipRows(rows, 18, 15)
		expect(result.shown).toHaveLength(15)
		expect(result.shown.at(-1)).toEqual({ seriesIndex: 18 })
		expect(result.shown.at(-2)).toEqual({ seriesIndex: 13 })
		expect(result.hidden).toBe(5)
	})
})
