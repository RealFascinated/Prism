import { describe, expect, test } from "bun:test"
import {
	capTooltipRows,
	isWithinSnapReach,
	pickHoveredSeries,
	populatedPoints,
	stackSpans,
} from "./time-series-points"

describe("populatedPoints", () => {
	test("drops empty buckets and converts to milliseconds", () => {
		expect(populatedPoints([10, 20, 30], [1, null, 3])).toEqual([
			{ value: [10000, 1], isolated: true },
			{ value: [30000, 3], isolated: true },
		])
	})

	test("marks only points without populated neighbours as isolated", () => {
		const points = populatedPoints([1, 2, 3, 4, 5], [1, 2, null, null, 5])
		expect(points.map((point) => point.isolated)).toEqual([false, false, true])
	})

	test("treats missing trailing values as empty", () => {
		expect(populatedPoints([1, 2], [4])).toEqual([
			{ value: [1000, 4], isolated: true },
		])
	})

	test("returns nothing for an empty series", () => {
		expect(populatedPoints([1, 2], [null, null])).toEqual([])
	})
})

describe("isWithinSnapReach", () => {
	test("reaches half a bucket so close points still pick the nearest", () => {
		expect(isWithinSnapReach(10, 24)).toBe(true)
		expect(isWithinSnapReach(13, 24)).toBe(false)
	})

	test("is capped for wide buckets and floored for tiny ones", () => {
		expect(isWithinSnapReach(28, 500)).toBe(true)
		expect(isWithinSnapReach(29, 500)).toBe(false)
		expect(isWithinSnapReach(8, 2)).toBe(true)
		expect(isWithinSnapReach(9, 2)).toBe(false)
	})

	test("rejects a lone far point", () => {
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

	test("returns undefined without candidates", () => {
		expect(pickHoveredSeries([], 10)).toBeUndefined()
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

	test("lists everything under the limit", () => {
		expect(capTooltipRows(rows.slice(0, 5), 0, 15)).toEqual({
			shown: rows.slice(0, 5),
			hidden: 0,
		})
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

	test("works without a highlighted row", () => {
		expect(capTooltipRows(rows, undefined, 15).shown).toEqual(rows.slice(0, 15))
	})
})
