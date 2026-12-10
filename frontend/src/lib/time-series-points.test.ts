import { describe, expect, test } from "bun:test"
import { isWithinSnapReach, populatedPoints } from "./time-series-points"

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
